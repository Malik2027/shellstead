package com.shellstead.ui.sftp

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shellstead.ssh.SshSessionManager
import com.shellstead.sftp.SftpClient
import com.shellstead.sftp.ResumeDecision
import com.shellstead.sftp.ResumePolicy
import com.shellstead.sftp.ResumableTransfer
import com.shellstead.sftp.EditableText
import com.shellstead.sftp.SftpEditor
import com.shellstead.sftp.SftpFileEntry
import com.shellstead.sftp.TextEdit
import com.shellstead.sftp.TransferQueue
import com.shellstead.sftp.SftpTree
import com.shellstead.sftp.TreeSummary
import com.shellstead.sftp.TransferCancelledException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ViewModel for the SFTP file browser.
 */
class SftpViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "SftpViewModel"
    }

    private var sftpClient: SftpClient? = null

    private val _currentPath = MutableStateFlow("/")
    val currentPath: StateFlow<String> = _currentPath.asStateFlow()

    private val _files = MutableStateFlow<List<SftpFileEntry>>(emptyList())
    val files: StateFlow<List<SftpFileEntry>> = _files.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _transferProgress = MutableStateFlow<TransferProgress?>(null)
    val transferProgress: StateFlow<TransferProgress?> = _transferProgress.asStateFlow()

    /**
     * Set when the user requests a download; the UI observes this and launches the
     * system "Save file" picker (CreateDocument) for [DownloadRequest.suggestedName].
     */
    private val _pendingDownload = MutableStateFlow<DownloadRequest?>(null)
    val pendingDownload: StateFlow<DownloadRequest?> = _pendingDownload.asStateFlow()

    data class DownloadRequest(
        val entry: SftpFileEntry,
        val suggestedName: String
    )

    data class TransferProgress(
        val fileName: String,
        val bytesTransferred: Long,
        val totalBytes: Long,
        val isUpload: Boolean
    )

    /** True while an upload or download is in flight; new transfers are rejected meanwhile. */
    val isTransferring: StateFlow<Boolean> = transferProgress.map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * Clears the current error banner.
     */
    fun clearError() {
        _error.value = null
    }

    /**
     * Requests cancellation of the in-flight transfer, if any.
     */
    fun cancelTransfer() {
        batchCancelRequested = true
        sftpClient?.cancelTransfer()
    }

    @Volatile
    private var batchCancelRequested = false

    // ------------------------------------------------------------------ several files at once
    /** Uploads [uris] one after another into the current folder. A failure is reported at the end; the rest still go. */
    fun uploadMany(uris: List<Uri>) {
        if (uris.isEmpty() || isTransferring.value) return
        if (uris.size == 1) { uploadFromUri(uris.single()); return }
        val client = sftpClient ?: run { _error.value = "Not connected"; return }
        _resumable.value = null
        val resolver = getApplication<Application>().contentResolver
        val targetDir = _currentPath.value
        batchCancelRequested = false

        viewModelScope.launch {
            val total = uris.size
            val named = withContext(Dispatchers.IO) { uris.map { it to (resolveDisplayName(resolver, it) ?: "file") } }
            _transferProgress.value = TransferProgress("Preparing\u2026", 0, 0, true)
            val outcome = withContext(Dispatchers.IO) {
                val byName = named.map { TransferQueue.Item(it.second) }
                val uriOf = named.mapIndexed { i, pair -> byName[i] to pair.first }.toMap()
                var index = 0
                TransferQueue.run(byName, { batchCancelRequested }, { i, item ->
                    index = i
                    _transferProgress.value = TransferProgress("${item.name} (${i + 1} of $total)", 0, 0, true)
                }) { item ->
                    val uri = uriOf.getValue(item)
                    val size = resolveSize(resolver, uri)
                    val input = runCatching { resolver.openInputStream(uri) }.getOrNull()
                        ?: return@run Result.failure(Exception("cannot read the file"))
                    client.uploadFile(input, SftpTree.joinRemote(targetDir, item.name), size) { done, t ->
                        _transferProgress.value = TransferProgress("${item.name} (${index + 1} of $total)", done, t, true)
                    }
                }
            }
            _transferProgress.value = null
            outcome.problem()?.let { _error.value = it }
            loadDirectory()
        }
    }

    // ------------------------------------------------------------------ text editor
    data class EditorSession(
        val name: String,
        val remotePath: String,
        val document: EditableText? = null,
        val loading: Boolean = true,
        val saving: Boolean = false,
        val error: String? = null
    )

    private val _editor = MutableStateFlow<EditorSession?>(null)
    val editor: StateFlow<EditorSession?> = _editor.asStateFlow()

    /** Opens a remote text file for editing; the screen shows the reason if it cannot be edited. */
    fun openEditor(entry: SftpFileEntry) {
        if (entry.isDirectory || isTransferring.value) return
        val client = sftpClient ?: run { _error.value = "Not connected"; return }
        val path = SftpTree.joinRemote(_currentPath.value, entry.filename)
        _editor.value = EditorSession(entry.filename, path)
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { SftpEditor(client).load(path) }
            val current = _editor.value ?: return@launch
            if (current.remotePath != path) return@launch
            _editor.value = loaded.fold(
                onSuccess = { current.copy(document = it, loading = false) },
                onFailure = { current.copy(loading = false, error = it.message ?: "Could not open the file") }
            )
        }
    }

    fun saveEditor(text: String) {
        val session = _editor.value ?: return
        val document = session.document ?: return
        val client = sftpClient ?: run { _editor.value = session.copy(error = "Not connected"); return }
        if (session.saving) return
        _editor.value = session.copy(saving = true, error = null)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { SftpEditor(client).save(session.remotePath, document, text) }
            result.fold(
                onSuccess = {
                    _editor.value = null
                    loadDirectory()
                },
                // The dialog stays open with the user's text intact, so nothing typed is lost.
                onFailure = { _editor.value = _editor.value?.copy(saving = false, error = it.message ?: "Could not save") }
            )
        }
    }

    fun closeEditor() {
        _editor.value = null
    }

    private val _resumable = MutableStateFlow<ResumableTransfer?>(null)
    /** A single-file transfer that stopped part-way; the UI offers to continue it. */
    val resumable: StateFlow<ResumableTransfer?> = _resumable.asStateFlow()

    fun dismissResumable() {
        _resumable.value = null
    }

    private fun resolveModified(resolver: android.content.ContentResolver, uri: Uri): Long? {
        runCatching {
            resolver.query(uri, arrayOf(android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) return c.getLong(0).takeIf { it > 0 }
            }
        }
        return null
    }

    /** Continues the interrupted transfer where it stopped, or starts it again if that would not be safe. */
    fun resumeTransfer() {
        val record = _resumable.value ?: return
        if (isTransferring.value) return
        val client = sftpClient ?: run { _error.value = "Not connected. Reopen the connection to continue."; return }
        _resumable.value = null
        val resolver = getApplication<Application>().contentResolver
        val uri = Uri.parse(record.localUri)

        _transferProgress.value = TransferProgress(record.name, 0, record.sourceSize, record.isUpload)
        viewModelScope.launch {
            val failure = withContext(Dispatchers.IO) {
                try {
                    if (record.isUpload) continueUpload(client, resolver, uri, record) else continueDownload(client, resolver, uri, record)
                } catch (e: Exception) {
                    e
                }
            }
            _transferProgress.value = null
            when {
                failure == null -> if (record.isUpload) loadDirectory()
                failure is TransferCancelledException -> _resumable.value = record
                else -> {
                    _error.value = "${if (record.isUpload) "Upload" else "Download"} failed: ${failure.message}"
                    _resumable.value = record
                }
            }
        }
    }

    private suspend fun continueDownload(client: SftpClient, resolver: android.content.ContentResolver, uri: Uri, record: ResumableTransfer): Exception? {
        val now = client.getFileInfo(record.remotePath).getOrElse { return it as? Exception ?: Exception(it.message) }
        val decision = ResumePolicy.forDownload(record, resolveSize(resolver, uri), now.size, now.lastModified.takeIf { it > 0 })
        val offset = (decision as? ResumeDecision.Resume)?.offset ?: 0L
        if (decision is ResumeDecision.Restart) _error.value = "Starting again from the beginning: ${decision.reason}."
        val output = runCatching { resolver.openOutputStream(uri, if (offset > 0) "wa" else "wt") }.getOrNull()
            ?: return Exception(if (offset > 0) "This location does not allow continuing a saved file. Download it again." else "Cannot open destination for writing")
        return client.downloadFile(record.remotePath, output, resumeAt = offset) { done, total ->
            _transferProgress.value = TransferProgress(record.name, done, total, false)
        }.exceptionOrNull() as? Exception
    }

    private suspend fun continueUpload(client: SftpClient, resolver: android.content.ContentResolver, uri: Uri, record: ResumableTransfer): Exception? {
        val localSize = resolveSize(resolver, uri)
        val remoteBytes = client.getFileInfo(record.remotePath).map { it.size }.getOrDefault(0L)
        val decision = ResumePolicy.forUpload(record, remoteBytes, localSize, resolveModified(resolver, uri))
        val resume = decision is ResumeDecision.Resume
        if (decision is ResumeDecision.Restart) _error.value = "Starting again from the beginning: ${decision.reason}."
        val input = runCatching { resolver.openInputStream(uri) }.getOrNull() ?: return Exception("Cannot read the selected file")
        return client.uploadFile(input, record.remotePath, localSize, resume = resume) { done, total ->
            _transferProgress.value = TransferProgress(record.name, done, total, true)
        }.exceptionOrNull() as? Exception
    }

    private val _pendingFolder = MutableStateFlow<SftpFileEntry?>(null)
    val pendingFolder: StateFlow<SftpFileEntry?> = _pendingFolder.asStateFlow()

    /** Arms a folder download so the UI can show the system folder picker. */
    fun requestFolderDownload(entry: SftpFileEntry) {
        if (isTransferring.value || !entry.isDirectory) return
        _pendingFolder.value = entry
    }

    fun cancelFolderRequest() {
        _pendingFolder.value = null
    }

    /** Downloads the pending folder, with everything inside it, into a new subfolder of [treeUri]. */
    fun downloadFolderTo(treeUri: Uri) {
        val entry = _pendingFolder.value ?: return
        _pendingFolder.value = null
        val client = sftpClient ?: run { _error.value = "Not connected"; return }
        val remoteRoot = SftpTree.joinRemote(_currentPath.value, entry.filename)
        val resolver = getApplication<Application>().contentResolver

        batchCancelRequested = false
        _transferProgress.value = TransferProgress("Reading ${entry.filename}\u2026", 0, 0, false)
        viewModelScope.launch {
            val message = withContext(Dispatchers.IO) {
                try {
                    val plan = SftpTree.plan(remoteRoot, { client.listFiles(it) }).getOrElse {
                        return@withContext "Could not read the folder: ${it.message}"
                    }
                    val sink = SafTreeSink(resolver, treeUri, entry.filename)
                    if (!sink.prepare()) return@withContext "Could not create a folder in the chosen location."
                    val result = SftpTree.download(client, remoteRoot, plan, sink, { batchCancelRequested }) { done, total, current ->
                        _transferProgress.value = TransferProgress(current, done, total, false)
                    }
                    TreeSummary.describe(entry.filename, plan, result)
                } catch (e: Exception) {
                    "Folder download failed: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            _transferProgress.value = null
            message?.let { _error.value = it }
        }
    }

    /**
     * Opens an SFTP session on an existing connection.
     */
    fun connect(connectionId: Long) {
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null

            try {
                val sshConn = SshSessionManager.getInstance().getActiveConnection(connectionId)
                    ?: run {
                        _error.value = "SSH session not found. Please connect to the terminal first."
                        _isLoading.value = false
                        return@launch
                    }

                val session = sshConn.getSession()
                    ?: run {
                        _error.value = "SSH session is not available."
                        _isLoading.value = false
                        return@launch
                    }

                val client = SftpClient(session)
                val result = withContext(Dispatchers.IO) {
                    client.connect()
                }

                result.onSuccess {
                    sftpClient = client
                    _isConnected.value = true
                    // Load initial directory
                    loadDirectory()
                }.onFailure { e ->
                    _error.value = "Failed to initialize SFTP: ${e.message}"
                }
            } catch (e: Exception) {
                Log.e(TAG, "SFTP connect error", e)
                _error.value = e.message
            } finally {
                _isLoading.value = false
            }
        }
    }

    /**
     * Loads the current directory listing.
     */
    fun loadDirectory() {
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null

            try {
                val client = sftpClient ?: return@launch

                val pwdResult = withContext(Dispatchers.IO) {
                    client.getCurrentDirectory()
                }
                pwdResult.onSuccess { path ->
                    _currentPath.value = path
                }

                val listResult = withContext(Dispatchers.IO) {
                    client.listFiles()
                }
                listResult.onSuccess { entries ->
                    _files.value = entries
                }.onFailure { e ->
                    _error.value = "Failed to list directory: ${e.message}"
                }
            } catch (e: Exception) {
                Log.e(TAG, "Load directory error", e)
                _error.value = e.message
            } finally {
                _isLoading.value = false
            }
        }
    }

    /**
     * Navigates to the specified directory.
     */
    fun navigateTo(path: String) {
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null

            try {
                val client = sftpClient ?: return@launch
                val result = withContext(Dispatchers.IO) {
                    client.changeDirectory(path)
                }
                result.onSuccess {
                    loadDirectory()
                }.onFailure { e ->
                    _error.value = "Failed to open directory: ${e.message}"
                    _isLoading.value = false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Navigate error", e)
                _error.value = e.message
                _isLoading.value = false
            }
        }
    }

    /**
     * Goes up one directory level.
     */
    fun navigateUp() {
        navigateTo("..")
    }

    /**
     * Creates a new directory.
     */
    fun createDirectory(name: String) {
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val targetPath = if (_currentPath.value.endsWith("/")) {
                    "${_currentPath.value}$name"
                } else {
                    "${_currentPath.value}/$name"
                }
                val result = withContext(Dispatchers.IO) {
                    sftpClient?.createDirectory(targetPath)
                }
                result?.onSuccess {
                    loadDirectory()
                }?.onFailure { e ->
                    _error.value = "Failed to create directory: ${e.message}"
                    _isLoading.value = false
                }
            } catch (e: Exception) {
                _error.value = e.message
                _isLoading.value = false
            }
        }
    }

    /**
     * Deletes a file or directory.
     */
    fun deleteEntry(entry: SftpFileEntry) {
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val fullPath = "${_currentPath.value}/${entry.filename}"
                val result = withContext(Dispatchers.IO) {
                    if (entry.isDirectory) {
                        sftpClient?.removeDirectory(fullPath)
                    } else {
                        sftpClient?.deleteFile(fullPath)
                    }
                }
                result?.onSuccess {
                    loadDirectory()
                }?.onFailure { e ->
                    _error.value = "Failed to delete: ${e.message}"
                    _isLoading.value = false
                }
            } catch (e: Exception) {
                _error.value = e.message
                _isLoading.value = false
            }
        }
    }

    /**
     * Called when the user taps download on a file: arms a [DownloadRequest] so the UI
     * can launch the system save-file picker. Ignored while a transfer is active.
     */
    fun requestDownload(entry: SftpFileEntry) {
        if (isTransferring.value) return
        _resumable.value = null
        _pendingDownload.value = DownloadRequest(
            entry = entry,
            suggestedName = entry.filename
        )
    }

    /**
     * Called when the user dismisses the save-file picker without choosing a location.
     */
    fun cancelDownloadRequest() {
        _pendingDownload.value = null
    }

    /**
     * Downloads the pending file to the user-chosen destination URI (SAF).
     * Called by the UI with the result of ActivityResultContracts.CreateDocument.
     */
    fun downloadTo(uri: Uri) {
        val request = _pendingDownload.value ?: return
        _pendingDownload.value = null

        val entry = request.entry
        val remotePath = "${_currentPath.value}/${entry.filename}"

        _transferProgress.value = TransferProgress(
            fileName = entry.filename,
            bytesTransferred = 0,
            totalBytes = entry.size,
            isUpload = false
        )

        viewModelScope.launch {
            try {
                val resolver = getApplication<Application>().contentResolver
                val result = withContext(Dispatchers.IO) {
                    val output = resolver.openOutputStream(uri)
                        ?: return@withContext Result.failure(Exception("Cannot open destination for writing"))
                    sftpClient?.downloadFile(remotePath, output) { transferred, total ->
                        _transferProgress.value = TransferProgress(
                            fileName = entry.filename,
                            bytesTransferred = transferred,
                            totalBytes = total,
                            isUpload = false
                        )
                    } ?: Result.failure(Exception("Not connected"))
                }
                val interrupted = ResumableTransfer(false, entry.filename, remotePath, uri.toString(), entry.size, entry.lastModified.takeIf { it > 0 })
                result.fold(
                    onSuccess = { _transferProgress.value = null },
                    onFailure = { e ->
                        if (e is TransferCancelledException) {
                            _transferProgress.value = null
                        } else {
                            _error.value = "Download failed: ${e.message}"
                            _transferProgress.value = null
                        }
                        _resumable.value = interrupted
                    }
                )
            } catch (e: Exception) {
                _error.value = "Download failed: ${e.message}"
                _transferProgress.value = null
            }
        }
    }

    /**
     * Uploads the file behind [localUri] (from the system file picker) into the current
     * remote directory.
     */
    fun uploadFromUri(localUri: Uri) {
        if (isTransferring.value) return
        _resumable.value = null

        viewModelScope.launch {
            try {
                val resolver = getApplication<Application>().contentResolver

                // Resolve a display name for the destination file
                val displayName = withContext(Dispatchers.IO) {
                    resolveDisplayName(resolver, localUri)
                } ?: run {
                    _error.value = "Could not determine file name"
                    return@launch
                }

                val size = withContext(Dispatchers.IO) {
                    resolveSize(resolver, localUri)
                }

                val remotePath = if (_currentPath.value.endsWith("/")) {
                    "${_currentPath.value}$displayName"
                } else {
                    "${_currentPath.value}/$displayName"
                }

                _transferProgress.value = TransferProgress(
                    fileName = displayName,
                    bytesTransferred = 0,
                    totalBytes = size,
                    isUpload = true
                )

                val result = withContext(Dispatchers.IO) {
                    val input = resolver.openInputStream(localUri)
                        ?: return@withContext Result.failure(Exception("Cannot read selected file"))
                    sftpClient?.uploadFile(input, remotePath, size) { transferred, total ->
                        _transferProgress.value = TransferProgress(
                            fileName = displayName,
                            bytesTransferred = transferred,
                            totalBytes = total,
                            isUpload = true
                        )
                    } ?: Result.failure(Exception("Not connected"))
                }

                val interrupted = ResumableTransfer(true, displayName, remotePath, localUri.toString(), size, withContext(Dispatchers.IO) { resolveModified(resolver, localUri) })
                result.fold(
                    onSuccess = {
                        _transferProgress.value = null
                        loadDirectory()
                    },
                    onFailure = { e ->
                        if (e is TransferCancelledException) {
                            _transferProgress.value = null
                        } else {
                            _error.value = "Upload failed: ${e.message}"
                            _transferProgress.value = null
                        }
                        _resumable.value = interrupted
                    }
                )
            } catch (e: Exception) {
                _error.value = "Upload failed: ${e.message}"
                _transferProgress.value = null
            }
        }
    }

    private fun resolveDisplayName(resolver: android.content.ContentResolver, uri: Uri): String? {
        // Prefer the display name exposed by the DocumentsProvider
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { return it }
                    }
                }
            }
        }
        // Fall back to the last path segment
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun resolveSize(resolver: android.content.ContentResolver, uri: Uri): Long {
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        return cursor.getLong(idx)
                    }
                }
            }
        }
        return 0L
    }

    /**
     * Guesses a mime type for the given filename (used by the UI to pre-fill the
     * save-file picker).
     */
    fun mimeTypeFor(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
    }

    /**
     * Disconnects the SFTP session.
     */
    fun disconnect() {
        sftpClient?.cancelTransfer()
        sftpClient?.disconnect()
        sftpClient = null
        _isConnected.value = false
        _files.value = emptyList()
        _currentPath.value = "/"
        _transferProgress.value = null
        _pendingDownload.value = null
    }

    override fun onCleared() {
        super.onCleared()
        disconnect()
    }
}

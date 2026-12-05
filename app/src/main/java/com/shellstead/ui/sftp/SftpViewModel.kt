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
import com.shellstead.sftp.SftpFileEntry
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
        sftpClient?.cancelTransfer()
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
                result.fold(
                    onSuccess = { _transferProgress.value = null },
                    onFailure = { e ->
                        if (e is TransferCancelledException) {
                            _transferProgress.value = null
                        } else {
                            _error.value = "Download failed: ${e.message}"
                            _transferProgress.value = null
                        }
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

package com.shellstead.sftp

import android.util.Log
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.SftpProgressMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream

/** Thrown as the failure reason when the user cancels an in-flight transfer. */
class TransferCancelledException : Exception("Transfer cancelled")

/**
 * SFTP client providing file operations over an established SSH session.
 */
class SftpClient(private val session: Session) {
    companion object {
        private const val TAG = "SftpClient"
        private const val BUFFER_SIZE = 32768
    }

    private var channel: ChannelSftp? = null
    private var _isConnected = false
    val isConnected: Boolean get() = _isConnected

    /** Set by [cancelTransfer]; the active transfer's progress monitor aborts on the next chunk. */
    @Volatile
    private var transferCancelled = false

    /**
     * Requests cancellation of the in-flight transfer (if any). JSch aborts when the
     * progress monitor returns false, and the transfer fails with [TransferCancelledException].
     */
    fun cancelTransfer() {
        transferCancelled = true
    }

    /**
     * Opens the SFTP channel.
     */
    suspend fun connect(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            channel = session.openChannel("sftp") as ChannelSftp
            channel!!.connect()
            _isConnected = true
            Log.d(TAG, "SFTP channel connected")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "SFTP connect failed", e)
            Result.failure(e)
        }
    }

    /**
     * Lists files in the specified directory.
     */
    suspend fun listFiles(path: String = "."): Result<List<SftpFileEntry>> = withContext(Dispatchers.IO) {
        try {
            val entries = mutableListOf<SftpFileEntry>()
            @Suppress("UNCHECKED_CAST")
            val lsEntries = (channel?.ls(path) ?: emptyList<Any>()) as List<Any>
            for (entry in lsEntries) {
                val lsEntry = entry as? ChannelSftp.LsEntry ?: continue
                val attrs = lsEntry.attrs
                val sftpEntry = SftpFileEntry(
                    filename = lsEntry.filename,
                    longFilename = lsEntry.longname ?: "",
                    isDirectory = attrs.isDir(),
                    isSymlink = attrs.isLink(),
                    size = attrs.size,
                    permissions = attrs.permissions,
                    uid = attrs.getUId(),
                    gid = attrs.getGId(),
                    lastModified = attrs.getMTime() * 1000L,
                    owner = "",
                    group = ""
                )
                if (sftpEntry.filename != ".") {
                    entries.add(sftpEntry)
                }
            }
            // Sort: directories first, then by name
            entries.sortWith(compareByDescending<SftpFileEntry> { it.isDirectory }.thenBy { it.filename.lowercase() })
            Result.success(entries)
        } catch (e: SftpException) {
            Log.e(TAG, "SFTP list failed: ${e.message}", e)
            Result.failure(e)
        } catch (e: Exception) {
            Log.e(TAG, "SFTP list error", e)
            Result.failure(e)
        }
    }

    /**
     * Changes to the specified directory.
     */
    suspend fun changeDirectory(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            channel?.cd(path)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Gets the current working directory.
     */
    suspend fun getCurrentDirectory(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val pwd = channel?.pwd() ?: ""
            Result.success(pwd)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Creates a new directory.
     */
    suspend fun createDirectory(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            channel?.mkdir(path)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Removes a directory.
     */
    suspend fun removeDirectory(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            channel?.rmdir(path)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Deletes a file.
     */
    suspend fun deleteFile(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            channel?.rm(path)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Renames a file or directory.
     */
    suspend fun rename(oldPath: String, newPath: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            channel?.rename(oldPath, newPath)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Downloads a remote file to a local destination path.
     * The partial file is deleted if the transfer fails or is cancelled.
     */
    suspend fun downloadFile(remotePath: String, localPath: String, progressCallback: ((Long, Long) -> Unit)? = null): Result<Unit> =
        withContext(Dispatchers.IO) {
            val result = downloadFile(remotePath, File(localPath).outputStream(), progressCallback = progressCallback)
            if (result.isFailure) {
                runCatching { File(localPath).delete() }
            }
            result
        }

    /**
     * Downloads a remote file into the given stream (the stream is always closed afterwards).
     * With [resumeAt] > 0 only the bytes from that offset on are fetched; the caller must have kept the
     * first [resumeAt] bytes already (and must append to them).
     *
     * Progress callback receives (bytesTransferred, totalBytes) as CUMULATIVE values.
     * Note: JSch's [SftpProgressMonitor.count] delivers per-chunk deltas, so they are
     * accumulated here — do not pass the raw count() value through.
     */
    suspend fun downloadFile(
        remotePath: String,
        outputStream: OutputStream,
        resumeAt: Long = 0,
        progressCallback: ((Long, Long) -> Unit)? = null
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            transferCancelled = false
            try {
                val attrs = channel?.stat(remotePath)
                    ?: throw FileNotFoundException("File not found: $remotePath")
                val totalSize = attrs.size
                require(resumeAt in 0..totalSize) { "Cannot resume at $resumeAt of a $totalSize byte file" }
                // On a resume JSch reports the skipped bytes as its first progress tick, so counting
                // starts at zero here and the skipped part is included exactly once.
                var bytesReceived = 0L

                outputStream.use { output ->
                    val monitor = object : SftpProgressMonitor {
                        override fun init(op: Int, src: String, dest: String, max: Long) {
                            Log.d(TAG, "Download started: $src -> $dest ($max bytes)")
                        }

                        override fun count(bytes: Long): Boolean {
                            bytesReceived += bytes
                            progressCallback?.invoke(minOf(bytesReceived, totalSize), totalSize)
                            return !transferCancelled
                        }

                        override fun end() {
                            Log.d(TAG, "Download completed")
                        }
                    }
                    if (resumeAt > 0) channel!!.get(remotePath, output, monitor, ChannelSftp.RESUME, resumeAt)
                    else channel!!.get(remotePath, output, monitor)
                }
                // JSch's get() stops SILENTLY (no exception) when the monitor returns false,
                // so a "completed" call may actually be a cancelled/partial transfer.
                if (transferCancelled) throw TransferCancelledException()
                Result.success(Unit)
            } catch (e: Exception) {
                runCatching { outputStream.close() }
                Log.e(TAG, "Download failed", e)
                if (transferCancelled) Result.failure(TransferCancelledException()) else Result.failure(e)
            }
        }

    /**
     * Uploads a local file to a remote destination.
     */
    suspend fun uploadFile(localPath: String, remotePath: String, progressCallback: ((Long, Long) -> Unit)? = null): Result<Unit> =
        withContext(Dispatchers.IO) {
            val localFile = File(localPath)
            if (!localFile.exists()) {
                return@withContext Result.failure(FileNotFoundException("Local file not found: $localPath"))
            }
            uploadFile(localFile.inputStream(), remotePath, localFile.length(), progressCallback = progressCallback)
        }

    /**
     * Uploads the given stream to a remote destination (the stream is always closed afterwards).
     * With [resume], the file already at [remotePath] is treated as the start of this upload and only the
     * rest is sent. Only use that for a file this same upload left behind.
     *
     * Progress callback receives (bytesSent, totalSize) as CUMULATIVE values.
     */
    suspend fun uploadFile(
        inputStream: InputStream,
        remotePath: String,
        totalSize: Long,
        resume: Boolean = false,
        progressCallback: ((Long, Long) -> Unit)? = null
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            transferCancelled = false
            try {
                var bytesSent = 0L
                if (resume) {
                    // Continue after whatever the server already has: skip that much of the local file.
                    val have = channel!!.stat(remotePath).size
                    require(have in 0..totalSize) { "The remote file ($have bytes) is longer than the local file ($totalSize bytes)" }
                    bytesSent = have
                }
                inputStream.use { input ->
                    channel!!.put(input, remotePath, object : SftpProgressMonitor {
                        override fun init(op: Int, src: String, dest: String, max: Long) {
                            Log.d(TAG, "Upload started: $src -> $dest ($max bytes)")
                        }

                        override fun count(bytes: Long): Boolean {
                            bytesSent += bytes
                            progressCallback?.invoke(bytesSent, totalSize)
                            return !transferCancelled
                        }

                        override fun end() {
                            Log.d(TAG, "Upload completed")
                        }
                    }, if (resume) ChannelSftp.RESUME else ChannelSftp.OVERWRITE)
                }
                // JSch's put() also stops SILENTLY when the monitor returns false.
                if (transferCancelled) throw TransferCancelledException()
                Result.success(Unit)
            } catch (e: Exception) {
                runCatching { inputStream.close() }
                Log.e(TAG, "Upload failed", e)
                if (transferCancelled) Result.failure(TransferCancelledException()) else Result.failure(e)
            }
        }

    /**
     * Gets file attributes.
     */
    suspend fun getFileInfo(path: String): Result<SftpFileEntry> = withContext(Dispatchers.IO) {
        try {
            val attrs = channel?.stat(path) ?: return@withContext Result.failure(Exception("File not found"))
            val filename = path.substringAfterLast('/')
            val entry = SftpFileEntry(
                filename = filename,
                isDirectory = attrs.isDir(),
                isSymlink = attrs.isLink(),
                size = attrs.size,
                permissions = attrs.permissions,
                uid = attrs.getUId(),
                gid = attrs.getGId(),
                lastModified = attrs.getMTime() * 1000L
            )
            Result.success(entry)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Closes the SFTP channel.
     */
    fun disconnect() {
        try {
            channel?.disconnect()
        } catch (_: Exception) {}
        _isConnected = false
        channel = null
        Log.d(TAG, "SFTP disconnected")
    }
}

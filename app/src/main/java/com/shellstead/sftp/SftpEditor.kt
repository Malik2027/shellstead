package com.shellstead.sftp

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

/** Stops a read once it exceeds [limit] bytes, whatever size the server claimed. */
class LimitedOutputStream(private val limit: Int) : OutputStream() {
    private val buffer = ByteArrayOutputStream()
    val size: Int get() = buffer.size()
    fun toByteArray(): ByteArray = buffer.toByteArray()

    override fun write(b: Int) {
        if (buffer.size() + 1 > limit) throw IOException(TextEdit.tooLargeMessage(limit + 1L))
        buffer.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (buffer.size() + len > limit) throw IOException(TextEdit.tooLargeMessage(limit + 1L))
        buffer.write(b, off, len)
    }
}

class EditConflictException : Exception("The file changed on the server while you were editing it. Your text was not saved.")

/** Opens and saves small remote text files over an existing [SftpClient]. */
class SftpEditor(private val client: SftpClient) {

    suspend fun load(remotePath: String): Result<EditableText> {
        val info = client.getFileInfo(remotePath).getOrElse { return Result.failure(it) }
        if (info.isDirectory) return Result.failure(IllegalArgumentException("That is a folder, not a file."))
        TextEdit.tooLargeMessage(info.size)?.let { return Result.failure(IllegalArgumentException(it)) }

        val sink = LimitedOutputStream(TextEdit.MAX_BYTES)
        client.downloadFile(remotePath, sink).getOrElse { return Result.failure(it) }
        return TextEdit.open(sink.toByteArray(), info.size, info.lastModified.takeIf { it > 0 })
    }

    /**
     * Writes [edited] over [remotePath], keeping the file's permissions and owner (it is overwritten in place,
     * not replaced). Refuses with [EditConflictException] if the file is no longer the one that was opened.
     */
    suspend fun save(remotePath: String, original: EditableText, edited: String): Result<Unit> {
        val now = client.getFileInfo(remotePath).getOrElse { return Result.failure(it) }
        if (TextEdit.changedOnServer(original, now.size, now.lastModified.takeIf { it > 0 })) {
            return Result.failure(EditConflictException())
        }
        val bytes = TextEdit.encode(original, edited)
        if (bytes.size > TextEdit.MAX_BYTES) return Result.failure(IllegalArgumentException(TextEdit.tooLargeMessage(bytes.size.toLong())))
        return client.uploadFile(ByteArrayInputStream(bytes), remotePath, bytes.size.toLong())
    }
}

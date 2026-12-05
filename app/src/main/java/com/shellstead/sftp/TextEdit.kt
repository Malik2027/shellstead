package com.shellstead.sftp

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** A remote text file opened for editing, remembering how it was written so saving changes only what the user changed. */
class EditableText(
    /** The text as shown to the user: always `\n` line endings, no BOM. */
    val text: String,
    val hadBom: Boolean,
    val usesCrlf: Boolean,
    /** What the remote file looked like when it was read; used to detect changes made meanwhile. */
    val sizeWhenRead: Long,
    val modifiedWhenRead: Long?
)

object TextEdit {
    /** Larger files are refused: they are not what a phone editor is for, and a hostile server could send gigabytes. */
    const val MAX_BYTES = 256 * 1024

    private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    fun tooLargeMessage(size: Long): String? =
        if (size > MAX_BYTES) "This file is ${size / 1024} KB. Only files up to ${MAX_BYTES / 1024} KB can be edited here." else null

    /** Decodes [bytes] as UTF-8, or fails with a reason when the file is not plain text. */
    fun open(bytes: ByteArray, sizeWhenRead: Long, modifiedWhenRead: Long?): Result<EditableText> {
        if (bytes.size > MAX_BYTES) return Result.failure(IllegalArgumentException(tooLargeMessage(bytes.size.toLong())))
        if (bytes.any { it == 0.toByte() }) return Result.failure(IllegalArgumentException("This looks like a binary file, so it cannot be edited as text."))
        val hasBom = bytes.size >= 3 && bytes[0] == BOM[0] && bytes[1] == BOM[1] && bytes[2] == BOM[2]
        val body = if (hasBom) bytes.copyOfRange(3, bytes.size) else bytes
        val decoded = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body)).toString()
        } catch (e: CharacterCodingException) {
            return Result.failure(IllegalArgumentException("This file is not valid UTF-8 text, so editing it could damage it."))
        }
        val crlf = decoded.indexOf("\r\n")
        val lf = decoded.replace("\r\n", "").indexOf('\n')
        // CRLF files are written back as CRLF; a mixed file keeps the style of its majority.
        val usesCrlf = crlf >= 0 && (lf < 0 || decoded.split("\r\n").size >= decoded.replace("\r\n", "").split('\n').size)
        return Result.success(EditableText(decoded.replace("\r\n", "\n"), hasBom, usesCrlf, sizeWhenRead, modifiedWhenRead))
    }

    /** Turns edited text back into the bytes to store, in the file's original style. */
    fun encode(original: EditableText, edited: String): ByteArray {
        val unified = edited.replace("\r\n", "\n").replace('\r', '\n')
        val styled = if (original.usesCrlf) unified.replace("\n", "\r\n") else unified
        val body = styled.toByteArray(Charsets.UTF_8)
        return if (original.hadBom) BOM + body else body
    }

    /**
     * Whether the remote file is still the one that was read. Saving over a changed file would throw away
     * someone else's edit, so the caller refuses and tells the user.
     */
    fun changedOnServer(original: EditableText, sizeNow: Long, modifiedNow: Long?): Boolean {
        if (sizeNow != original.sizeWhenRead) return true
        val before = original.modifiedWhenRead
        return before != null && modifiedNow != null && before != modifiedNow
    }
}

/** Runs a list of transfers one after another, carrying on past failures. */
object TransferQueue {
    class Item(val name: String)

    class Outcome(val completed: Int, val failed: List<String>, val cancelledBeforeAll: Boolean, val total: Int) {
        /** A message when anything went wrong, null when every item went through. */
        fun problem(): String? {
            val parts = ArrayList<String>()
            if (cancelledBeforeAll) parts.add("Stopped after $completed of $total files.")
            if (failed.isNotEmpty()) {
                val more = if (failed.size > 1) " (and ${failed.size - 1} more)" else ""
                parts.add("${failed.size} file${if (failed.size == 1) "" else "s"} failed: ${failed.first()}$more.")
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
        }
    }

    /**
     * Runs [transfer] for each item in order. A failing item is recorded and the queue continues. When
     * [isCancelled] becomes true, or [transfer] reports cancellation, the rest is not started.
     */
    suspend fun run(
        items: List<Item>,
        isCancelled: () -> Boolean,
        onStart: (index: Int, item: Item) -> Unit,
        transfer: suspend (Item) -> Result<Unit>
    ): Outcome {
        var completed = 0
        val failed = ArrayList<String>()
        for ((index, item) in items.withIndex()) {
            if (isCancelled()) return Outcome(completed, failed, true, items.size)
            onStart(index, item)
            val result = transfer(item)
            val error = result.exceptionOrNull()
            when {
                error == null -> completed++
                error is TransferCancelledException -> return Outcome(completed, failed, true, items.size)
                else -> failed.add("${item.name}: ${error.message ?: error.javaClass.simpleName}")
            }
        }
        return Outcome(completed, failed, false, items.size)
    }
}

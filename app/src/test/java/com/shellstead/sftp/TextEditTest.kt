package com.shellstead.sftp

import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextEditTest {
    private fun open(bytes: ByteArray, modified: Long? = 1000) = TextEdit.open(bytes, bytes.size.toLong(), modified)

    @Test
    fun `plain text round trips byte for byte when nothing is edited`() {
        for (s in listOf("hello\n", "no newline at end", "a\nb\nc\n", "", "café 中文 😀\n", "tab\tand  spaces\n")) {
            val bytes = s.toByteArray()
            val doc = open(bytes).getOrThrow()
            assertContentEquals(bytes, TextEdit.encode(doc, doc.text), "round trip of ${s.take(20)}")
        }
    }

    @Test
    fun `a utf-8 byte order mark is kept`() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "hi\n".toByteArray()
        val doc = open(bytes).getOrThrow()
        assertTrue(doc.hadBom); assertEquals("hi\n", doc.text, "the BOM is not shown as text")
        assertContentEquals(bytes, TextEdit.encode(doc, doc.text))
    }

    @Test
    fun `windows line endings are shown as plain newlines and written back as they were`() {
        val bytes = "one\r\ntwo\r\nthree\r\n".toByteArray()
        val doc = open(bytes).getOrThrow()
        assertTrue(doc.usesCrlf); assertEquals("one\ntwo\nthree\n", doc.text)
        assertContentEquals(bytes, TextEdit.encode(doc, doc.text))
        assertContentEquals("one\r\nTWO\r\nthree\r\n".toByteArray(), TextEdit.encode(doc, "one\nTWO\nthree\n"))
    }

    @Test
    fun `unix files stay unix and stray carriage returns in the editor are tidied`() {
        val doc = open("a\nb\n".toByteArray()).getOrThrow()
        assertFalse(doc.usesCrlf)
        assertContentEquals("a\nb\nc\n".toByteArray(), TextEdit.encode(doc, "a\r\nb\rc\n"))
    }

    @Test
    fun `binary data is refused`() {
        assertTrue(open(byteArrayOf(1, 2, 0, 3)).exceptionOrNull()!!.message!!.contains("binary"))
        assertTrue(open("text\u0000more".toByteArray()).isFailure)
    }

    @Test
    fun `invalid utf-8 is refused instead of being silently damaged`() {
        val latin1 = "café".toByteArray(Charsets.ISO_8859_1)   // 0xE9 alone is not valid UTF-8
        assertTrue(open(latin1).exceptionOrNull()!!.message!!.contains("UTF-8"))
        assertTrue(open(byteArrayOf(0xC3.toByte())).isFailure, "a truncated sequence")
    }

    @Test
    fun `large files are refused with their size`() {
        assertNull(TextEdit.tooLargeMessage(TextEdit.MAX_BYTES.toLong()))
        assertTrue(TextEdit.tooLargeMessage(TextEdit.MAX_BYTES + 1L)!!.contains("256 KB"))
        assertTrue(open(ByteArray(TextEdit.MAX_BYTES + 1) { 'a'.code.toByte() }).isFailure)
        assertTrue(open(ByteArray(TextEdit.MAX_BYTES) { 'a'.code.toByte() }).isSuccess)
    }

    @Test
    fun `a file changed on the server is detected`() {
        val doc = TextEdit.open("x".toByteArray(), 1, 1000).getOrThrow()
        assertFalse(TextEdit.changedOnServer(doc, 1, 1000))
        assertTrue(TextEdit.changedOnServer(doc, 2, 1000))
        assertTrue(TextEdit.changedOnServer(doc, 1, 2000))
        assertFalse(TextEdit.changedOnServer(doc, 1, null), "an unknown time is not a change")
        val noTime = TextEdit.open("x".toByteArray(), 1, null).getOrThrow()
        assertFalse(TextEdit.changedOnServer(noTime, 1, 5555))
    }
}

class TransferQueueTest {
    private fun items(n: Int) = (1..n).map { TransferQueue.Item("f$it") }

    private fun run(list: List<TransferQueue.Item>, cancelAfter: Int = Int.MAX_VALUE, transfer: (TransferQueue.Item) -> Result<Unit>): TransferQueue.Outcome {
        var started = 0
        return runBlocking { TransferQueue.run(list, { started > cancelAfter }, { _, _ -> started++ }, { transfer(it) }) }
    }

    @Test
    fun `everything succeeding reports nothing`() {
        val out = run(items(4)) { Result.success(Unit) }
        assertEquals(4, out.completed); assertNull(out.problem())
    }

    @Test
    fun `a failure does not stop the rest and is named`() {
        val out = run(items(4)) { if (it.name == "f2") Result.failure(Exception("denied")) else Result.success(Unit) }
        assertEquals(3, out.completed)
        assertEquals(listOf("f2: denied"), out.failed)
        assertTrue(out.problem()!!.contains("1 file failed: f2: denied"))
    }

    @Test
    fun `several failures are summarised`() {
        val out = run(items(5)) { if (it.name in setOf("f1", "f3", "f5")) Result.failure(Exception("x")) else Result.success(Unit) }
        assertTrue(out.problem()!!.contains("3 files failed: f1: x (and 2 more)"))
    }

    @Test
    fun `a cancel inside a transfer stops the queue`() {
        val seen = mutableListOf<String>()
        val out = run(items(5)) { seen.add(it.name); if (it.name == "f3") Result.failure(TransferCancelledException()) else Result.success(Unit) }
        assertEquals(listOf("f1", "f2", "f3"), seen)
        assertTrue(out.cancelledBeforeAll); assertEquals(2, out.completed)
        assertTrue(out.problem()!!.contains("Stopped after 2 of 5"))
    }

    @Test
    fun `a cancel between files stops before the next one starts`() {
        val seen = mutableListOf<String>()
        val out = run(items(5), cancelAfter = 2) { seen.add(it.name); Result.success(Unit) }
        assertEquals(listOf("f1", "f2", "f3"), seen)
        assertTrue(out.cancelledBeforeAll)
    }

    @Test
    fun `an empty queue is fine`() {
        val out = run(emptyList()) { Result.success(Unit) }
        assertEquals(0, out.completed); assertNull(out.problem())
    }

    @Test
    fun `items run in order`() {
        val seen = mutableListOf<String>()
        run(items(6)) { seen.add(it.name); Result.success(Unit) }
        assertEquals(listOf("f1", "f2", "f3", "f4", "f5", "f6"), seen)
    }
}

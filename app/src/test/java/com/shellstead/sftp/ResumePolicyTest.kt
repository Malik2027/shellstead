package com.shellstead.sftp

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ResumePolicyTest {
    private fun record(upload: Boolean, size: Long = 1000, modified: Long? = 5000) =
        ResumableTransfer(upload, "f.bin", "/d/f.bin", "content://x", size, modified)

    // ----------------------------------------------------------------- downloads
    @Test
    fun `a download resumes at the saved size when the server file is unchanged`() {
        val d = ResumePolicy.forDownload(record(false), partialBytes = 400, remoteSizeNow = 1000, remoteModifiedNow = 5000)
        assertEquals(ResumeDecision.Resume(400), d)
    }

    @Test
    fun `a download restarts if the server file changed size or time`() {
        assertIs<ResumeDecision.Restart>(ResumePolicy.forDownload(record(false), 400, 1001, 5000))
        assertIs<ResumeDecision.Restart>(ResumePolicy.forDownload(record(false), 400, 1000, 6000))
    }

    @Test
    fun `an unknown modification time is not treated as a change`() {
        assertEquals(ResumeDecision.Resume(400), ResumePolicy.forDownload(record(false, modified = null), 400, 1000, 7777))
        assertEquals(ResumeDecision.Resume(400), ResumePolicy.forDownload(record(false), 400, 1000, null))
    }

    @Test
    fun `a download restarts when nothing was saved or the saved file is too long`() {
        assertIs<ResumeDecision.Restart>(ResumePolicy.forDownload(record(false), 0, 1000, 5000))
        assertIs<ResumeDecision.Restart>(ResumePolicy.forDownload(record(false), -1, 1000, 5000))
        assertIs<ResumeDecision.Restart>(ResumePolicy.forDownload(record(false), 1001, 1000, 5000))
    }

    @Test
    fun `a download that is already complete resumes at the end, fetching nothing`() {
        assertEquals(ResumeDecision.Resume(1000), ResumePolicy.forDownload(record(false), 1000, 1000, 5000))
    }

    // ------------------------------------------------------------------- uploads
    @Test
    fun `an upload resumes after what the server has when the local file is unchanged`() {
        assertEquals(ResumeDecision.Resume(250), ResumePolicy.forUpload(record(true), 250, 1000, 5000))
    }

    @Test
    fun `an upload restarts if the local file changed`() {
        assertIs<ResumeDecision.Restart>(ResumePolicy.forUpload(record(true), 250, 999, 5000))
        assertIs<ResumeDecision.Restart>(ResumePolicy.forUpload(record(true), 250, 1000, 4000))
    }

    @Test
    fun `an upload restarts when the server file is empty or longer than the local one`() {
        assertIs<ResumeDecision.Restart>(ResumePolicy.forUpload(record(true), 0, 1000, 5000))
        assertIs<ResumeDecision.Restart>(ResumePolicy.forUpload(record(true), 1001, 1000, 5000))
    }

    @Test
    fun `every restart explains itself`() {
        val reasons = listOf(
            ResumePolicy.forDownload(record(false), 400, 1, 5000),
            ResumePolicy.forDownload(record(false), 0, 1000, 5000),
            ResumePolicy.forDownload(record(false), 2000, 1000, 5000),
            ResumePolicy.forUpload(record(true), 250, 1, 5000),
            ResumePolicy.forUpload(record(true), 0, 1000, 5000),
            ResumePolicy.forUpload(record(true), 2000, 1000, 5000)
        ).map { (it as ResumeDecision.Restart).reason }
        assertTrue(reasons.all { it.length > 10 }, "$reasons")
        assertEquals(reasons.size, reasons.toSet().size, "each case has its own reason")
    }

    @Test
    fun `the prompt names the file and the direction`() {
        assertEquals("Download of \"f.bin\" was interrupted.", ResumePolicy.describe(record(false)))
        assertEquals("Upload of \"f.bin\" was interrupted.", ResumePolicy.describe(record(true)))
    }
}

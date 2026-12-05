package com.shellstead.sftp

/**
 * A single-file transfer that stopped part-way and may be continued.
 *
 * [sourceSize] and [sourceModified] describe the thing the data comes FROM when the transfer started: the
 * remote file for a download, the local file for an upload. If that changed, the bytes already transferred
 * belong to a different version, and continuing would silently produce a corrupt file.
 */
class ResumableTransfer(
    val isUpload: Boolean,
    val name: String,
    val remotePath: String,
    val localUri: String,
    val sourceSize: Long,
    /** Milliseconds, or null when the source did not report a modification time. */
    val sourceModified: Long?
)

sealed interface ResumeDecision {
    /** Continue after [offset] bytes that are already in place. */
    data class Resume(val offset: Long) : ResumeDecision

    /** Do not continue; start again from the beginning, because [reason]. */
    data class Restart(val reason: String) : ResumeDecision
}

object ResumePolicy {

    /**
     * @param partialBytes how many bytes of the download are really in the local file now
     * @param remoteSizeNow / [remoteModifiedNow] the remote file as it is now
     */
    fun forDownload(
        record: ResumableTransfer,
        partialBytes: Long,
        remoteSizeNow: Long,
        remoteModifiedNow: Long?
    ): ResumeDecision {
        if (changed(record, remoteSizeNow, remoteModifiedNow)) return ResumeDecision.Restart("the file changed on the server")
        if (partialBytes <= 0) return ResumeDecision.Restart("nothing had been saved yet")
        if (partialBytes > remoteSizeNow) return ResumeDecision.Restart("the saved file is longer than the original")
        return ResumeDecision.Resume(partialBytes)
    }

    /**
     * @param remoteBytes how many bytes of the upload the server really has now
     * @param localSizeNow / [localModifiedNow] the local file as it is now
     */
    fun forUpload(
        record: ResumableTransfer,
        remoteBytes: Long,
        localSizeNow: Long,
        localModifiedNow: Long?
    ): ResumeDecision {
        if (changed(record, localSizeNow, localModifiedNow)) return ResumeDecision.Restart("the local file changed")
        if (remoteBytes <= 0) return ResumeDecision.Restart("nothing had been uploaded yet")
        if (remoteBytes > localSizeNow) return ResumeDecision.Restart("the file on the server is longer than yours")
        return ResumeDecision.Resume(remoteBytes)
    }

    /** Size must match; modification time is compared only when both sides know it. */
    private fun changed(record: ResumableTransfer, sizeNow: Long, modifiedNow: Long?): Boolean {
        if (sizeNow != record.sourceSize) return true
        val before = record.sourceModified
        return before != null && modifiedNow != null && before != modifiedNow
    }

    /** "Interrupted at 40%" style text for the prompt. */
    fun describe(record: ResumableTransfer): String =
        "${if (record.isUpload) "Upload" else "Download"} of \"${record.name}\" was interrupted."
}

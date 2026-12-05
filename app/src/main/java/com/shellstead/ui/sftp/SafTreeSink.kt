package com.shellstead.ui.sftp

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import com.shellstead.sftp.TreeSink
import java.io.OutputStream

/**
 * Writes a downloaded folder into a directory the user picked with the system folder picker.
 * Everything goes inside a new subfolder named [folderName], so it never mixes with existing files.
 * Names were already vetted by the planner, and the document provider rejects path tricks too.
 */
class SafTreeSink(
    private val resolver: ContentResolver,
    private val treeUri: Uri,
    private val folderName: String
) : TreeSink {

    private val directories = HashMap<List<String>, Uri>()
    private val files = HashMap<List<String>, Uri>()

    /** Creates the destination subfolder. False if the provider refused. */
    fun prepare(): Boolean {
        val picked = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        val root = runCatching {
            DocumentsContract.createDocument(resolver, picked, DocumentsContract.Document.MIME_TYPE_DIR, folderName)
        }.getOrNull() ?: return false
        directories[emptyList()] = root
        return true
    }

    override fun createDirectory(path: List<String>): Boolean {
        val parent = directories[path.dropLast(1)] ?: return false
        val created = runCatching {
            DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, path.last())
        }.getOrNull() ?: return false
        directories[path] = created
        return true
    }

    override fun openFile(path: List<String>): OutputStream? {
        val parent = directories[path.dropLast(1)] ?: return null
        val created = runCatching {
            DocumentsContract.createDocument(resolver, parent, "application/octet-stream", path.last())
        }.getOrNull() ?: return null
        files[path] = created
        return runCatching { resolver.openOutputStream(created) }.getOrNull()
    }

    override fun discard(path: List<String>) {
        files.remove(path)?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
    }
}

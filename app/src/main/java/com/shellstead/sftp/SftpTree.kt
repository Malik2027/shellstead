package com.shellstead.sftp

/**
 * Names that are safe to create on this device. A hostile or buggy server could list an entry called
 * "../../x" or "a/b"; writing it locally would escape the folder the user chose. Everything that
 * comes from the server is checked here before it becomes a local file name.
 */
object SafeNames {
    const val MAX_LENGTH = 255

    fun isSafeComponent(name: String): Boolean =
        name.isNotEmpty() &&
            name.length <= MAX_LENGTH &&
            name != "." && name != ".." &&
            name.none { it == '/' || it == '\\' || it.code < 32 || it.code == 127 }
}

/** One file or folder inside a planned download. [path] is relative to the folder being downloaded. */
class RemoteNode(val path: List<String>, val isDirectory: Boolean, val size: Long) {
    val name: String get() = path.last()
    val parent: List<String> get() = path.dropLast(1)
}

class TreeLimits(
    val maxEntries: Int = 20_000,
    val maxDepth: Int = 32,
    val maxBytes: Long = Long.MAX_VALUE
)

/** What a folder download will do. Parents always come before their children. */
class TreePlan(
    val nodes: List<RemoteNode>,
    /** Entries that will not be downloaded, each with a short reason (links, unsafe names). */
    val skipped: List<String>
) {
    val totalBytes: Long get() = nodes.filter { !it.isDirectory }.sumOf { it.size }
    val fileCount: Int get() = nodes.count { !it.isDirectory }
    val folderCount: Int get() = nodes.count { it.isDirectory }
}

/** Where a downloaded tree is written. The app backs it with the system folder picker; tests use plain files. */
interface TreeSink {
    /** Creates the folder at [path] (relative to the chosen destination). False if it could not be created. */
    fun createDirectory(path: List<String>): Boolean

    /** Opens a new file for writing, or null if it cannot be created. The caller closes the stream. */
    fun openFile(path: List<String>): java.io.OutputStream?

    /** Removes a file that was left incomplete by a failure or cancellation. */
    fun discard(path: List<String>)
}

class TreeResult(
    val filesDownloaded: Int,
    val bytesDownloaded: Long,
    /** Files that could not be downloaded, each with the reason. */
    val failed: List<String>,
    val cancelled: Boolean
)

object TreeSummary {
    /** A message for the user when a folder download was not completely clean, or null when it was. */
    fun describe(folder: String, plan: TreePlan, result: TreeResult): String? {
        val problems = ArrayList<String>()
        if (result.cancelled) {
            problems.add("Download of \"$folder\" cancelled after ${result.filesDownloaded} of ${plan.fileCount} files.")
        }
        if (result.failed.isNotEmpty()) {
            val first = result.failed.first()
            val more = if (result.failed.size > 1) " (and ${result.failed.size - 1} more)" else ""
            problems.add("${result.failed.size} file${if (result.failed.size == 1) "" else "s"} could not be downloaded: $first$more.")
        }
        if (plan.skipped.isNotEmpty()) {
            problems.add("${plan.skipped.size} item${if (plan.skipped.size == 1) " was" else "s were"} skipped (links or unsafe names).")
        }
        return problems.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }
}

class TreeTooLargeException(message: String) : Exception(message)

object SftpTree {

    /**
     * Walks [remoteRoot] and returns everything under it. Symbolic links are never followed (so a link
     * loop cannot run forever and a link cannot pull in files from elsewhere) and unsafe names are
     * skipped. Throws [TreeTooLargeException] past [limits], so a huge tree is refused up front.
     */
    suspend fun plan(
        remoteRoot: String,
        list: suspend (String) -> Result<List<SftpFileEntry>>,
        limits: TreeLimits = TreeLimits()
    ): Result<TreePlan> {
        val nodes = ArrayList<RemoteNode>()
        val skipped = ArrayList<String>()
        var bytes = 0L
        // Depth-first, children pushed in reverse so they come out in listing order.
        val stack = ArrayDeque<Pair<List<String>, String>>()
        stack.addLast(emptyList<String>() to remoteRoot)

        while (stack.isNotEmpty()) {
            val (relative, remotePath) = stack.removeLast()
            val entries = list(remotePath).getOrElse { return Result.failure(it) }
            val children = ArrayList<Pair<List<String>, String>>()

            for (entry in entries) {
                val name = entry.filename
                if (name == "." || name == "..") continue
                val childPath = relative + name
                if (!SafeNames.isSafeComponent(name)) {
                    skipped.add("${childPath.joinToString("/")}: unsafe name")
                    continue
                }
                if (entry.isSymlink) {
                    skipped.add("${childPath.joinToString("/")}: symbolic link")
                    continue
                }
                if (nodes.size + 1 > limits.maxEntries) {
                    return Result.failure(TreeTooLargeException("This folder has more than ${limits.maxEntries} items."))
                }
                if (entry.isDirectory) {
                    if (childPath.size > limits.maxDepth) {
                        return Result.failure(TreeTooLargeException("This folder is nested more than ${limits.maxDepth} levels deep."))
                    }
                    nodes.add(RemoteNode(childPath, true, 0))
                    children.add(childPath to joinRemote(remotePath, name))
                } else {
                    val size = entry.size.coerceAtLeast(0)
                    bytes += size
                    if (bytes > limits.maxBytes) {
                        return Result.failure(TreeTooLargeException("This folder is larger than the allowed download size."))
                    }
                    nodes.add(RemoteNode(childPath, false, size))
                }
            }
            children.asReversed().forEach { stack.addLast(it) }
        }
        return Result.success(TreePlan(nodes, skipped))
    }

    fun joinRemote(parent: String, name: String): String =
        if (parent.endsWith("/")) parent + name else "$parent/$name"

    /**
     * Downloads every node of [plan] from [remoteRoot] into [sink]. One failing file does not stop the rest;
     * it is reported in [TreeResult.failed]. [isCancelled] is checked between files and the file in flight
     * is also cancelled through the client, so a cancel is honoured within a chunk.
     */
    suspend fun download(
        client: SftpClient,
        remoteRoot: String,
        plan: TreePlan,
        sink: TreeSink,
        isCancelled: () -> Boolean,
        onProgress: (bytesDone: Long, bytesTotal: Long, current: String) -> Unit
    ): TreeResult {
        val total = plan.totalBytes
        var done = 0L
        var files = 0
        val failed = ArrayList<String>()

        for (node in plan.nodes) {
            if (isCancelled()) return TreeResult(files, done, failed, cancelled = true)
            val label = node.path.joinToString("/")
            if (node.isDirectory) {
                if (!sink.createDirectory(node.path)) failed.add("$label: could not create folder")
                continue
            }
            val remote = node.path.fold(remoteRoot) { acc, part -> joinRemote(acc, part) }
            val out = sink.openFile(node.path)
            if (out == null) {
                failed.add("$label: could not create file")
                done += node.size
                continue
            }
            val before = done
            val result = client.downloadFile(remote, out) { transferred, _ ->
                onProgress(before + transferred, total, label)
                if (isCancelled()) client.cancelTransfer()
            }
            val error = result.exceptionOrNull()
            when {
                error is TransferCancelledException -> {
                    sink.discard(node.path)
                    return TreeResult(files, before, failed, cancelled = true)
                }
                error != null -> {
                    sink.discard(node.path)
                    failed.add("$label: ${error.message ?: error.javaClass.simpleName}")
                    done = before + node.size
                }
                else -> {
                    files++
                    done = before + node.size
                }
            }
        }
        return TreeResult(files, done, failed, cancelled = false)
    }
}

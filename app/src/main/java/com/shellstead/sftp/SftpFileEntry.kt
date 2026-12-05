package com.shellstead.sftp

import java.nio.file.attribute.PosixFilePermission

/**
 * Represents a file or directory entry from an SFTP listing.
 */
data class SftpFileEntry(
    val filename: String,
    val longFilename: String = "",
    val isDirectory: Boolean = false,
    val isSymlink: Boolean = false,
    val size: Long = 0,
    val permissions: Int = 0,
    val uid: Int = 0,
    val gid: Int = 0,
    val lastModified: Long = 0,
    val owner: String = "",
    val group: String = ""
) {
    val permissionString: String
        get() {
            val sb = StringBuilder(10)
            sb.append(if (isDirectory) 'd' else if (isSymlink) 'l' else '-')
            sb.append(if (permissions and 0x100 != 0) 'r' else '-') // owner read
            sb.append(if (permissions and 0x80 != 0) 'w' else '-')  // owner write
            sb.append(if (permissions and 0x40 != 0) 'x' else '-')  // owner execute
            sb.append(if (permissions and 0x20 != 0) 'r' else '-')  // group read
            sb.append(if (permissions and 0x10 != 0) 'w' else '-')  // group write
            sb.append(if (permissions and 0x08 != 0) 'x' else '-')  // group execute
            sb.append(if (permissions and 0x04 != 0) 'r' else '-')  // other read
            sb.append(if (permissions and 0x02 != 0) 'w' else '-')  // other write
            sb.append(if (permissions and 0x01 != 0) 'x' else '-')  // other execute
            return sb.toString()
        }

    val formattedSize: String
        get() {
            return when {
                size < 1024 -> "$size B"
                size < 1024 * 1024 -> String.format("%.1f KB", size / 1024.0)
                size < 1024 * 1024 * 1024 -> String.format("%.1f MB", size / (1024.0 * 1024.0))
                else -> String.format("%.1f GB", size / (1024.0 * 1024.0 * 1024.0))
            }
        }

    val isParent: Boolean get() = filename == ".."
    val isCurrent: Boolean get() = filename == "."
}



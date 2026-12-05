package com.shellstead.sftp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SftpFileEntryTest {

    @Test
    fun `permissionString renders directory with rwxr-xr-x`() {
        val dir = SftpFileEntry(
            filename = "documents",
            isDirectory = true,
            permissions = 0b111_101_101 // 0755
        )
        assertEquals("drwxr-xr-x", dir.permissionString)
    }

    @Test
    fun `permissionString renders regular file 644`() {
        val file = SftpFileEntry(filename = "a.txt", permissions = 0b110_100_100)
        assertEquals("-rw-r--r--", file.permissionString)
    }

    @Test
    fun `permissionString renders symlink flag`() {
        val link = SftpFileEntry(filename = "link", isSymlink = true, permissions = 0b111_101_101)
        assertEquals("lrwxr-xr-x", link.permissionString)
    }

    @Test
    fun `permissionString with no permissions shows all dashes`() {
        val entry = SftpFileEntry(filename = "locked", permissions = 0)
        // 1 type char + 9 permission chars, like ls -l
        assertEquals("----------", entry.permissionString)
    }

    @Test
    fun `permissionString executable for all`() {
        val entry = SftpFileEntry(filename = "run.sh", permissions = 0b111_111_111)
        assertEquals("-rwxrwxrwx", entry.permissionString)
    }

    @Test
    fun `formattedSize for bytes below 1KB`() {
        assertEquals("512 B", SftpFileEntry(filename = "f", size = 512).formattedSize)
    }

    @Test
    fun `formattedSize for exactly 1023 bytes stays in B`() {
        assertEquals("1023 B", SftpFileEntry(filename = "f", size = 1023).formattedSize)
    }

    @Test
    fun `formattedSize for KB range`() {
        assertEquals("1.5 KB", SftpFileEntry(filename = "f", size = 1536).formattedSize)
    }

    @Test
    fun `formattedSize for MB range`() {
        assertEquals("2.0 MB", SftpFileEntry(filename = "f", size = 2 * 1024 * 1024).formattedSize)
    }

    @Test
    fun `formattedSize for GB range`() {
        assertEquals(
            "1.0 GB",
            SftpFileEntry(filename = "f", size = 1024L * 1024 * 1024).formattedSize
        )
    }

    @Test
    fun `formattedSize zero bytes`() {
        assertEquals("0 B", SftpFileEntry(filename = "f", size = 0).formattedSize)
    }

    @Test
    fun `isParent and isCurrent detect dot entries`() {
        val parent = SftpFileEntry(filename = "..")
        val current = SftpFileEntry(filename = ".")
        val normal = SftpFileEntry(filename = "etc")
        assertTrue(parent.isParent)
        assertTrue(current.isCurrent)
        assertFalse(normal.isParent)
        assertFalse(normal.isCurrent)
    }

    @Test
    fun `defaults are sensible`() {
        val entry = SftpFileEntry(filename = "x")
        assertEquals("", entry.longFilename)
        assertFalse(entry.isDirectory)
        assertFalse(entry.isSymlink)
        assertEquals(0L, entry.size)
        assertEquals(0, entry.uid)
        assertEquals(0, entry.gid)
    }
}

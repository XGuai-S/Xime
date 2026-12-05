package com.kingzcheung.xime.clipboard.sync

import com.kingzcheung.xime.RepoFiles
import com.kingzcheung.xime.clipboard.ClipboardManager
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardSyncImageMemoryTest {
    @Test
    fun `bounded file reader returns exact bytes within cap`() {
        val file = File.createTempFile("clipboard-image", ".bin")
        try {
            val expected = ByteArray(128 * 1024) { (it % 251).toByte() }
            file.writeBytes(expected)
            assertArrayEquals(expected, ClipboardSyncBridge.readImageFileBounded(file, expected.size.toLong()))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `bounded file reader rejects empty and over-limit files`() {
        val file = File.createTempFile("clipboard-image", ".bin")
        try {
            assertNull(ClipboardSyncBridge.readImageFileBounded(file, 1))
            file.writeBytes(byteArrayOf(1, 2, 3, 4))
            assertNull(ClipboardSyncBridge.readImageFileBounded(file, 3))
            assertNull(ClipboardSyncBridge.readImageFileBounded(file, 0))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `the same persisted image hash avoids another full payload read`() {
        assertTrue(ClipboardSyncBridge.imageAlreadyPushed("a".repeat(64), "a".repeat(64)))
        assertFalse(ClipboardSyncBridge.imageAlreadyPushed("", ""))
        assertFalse(ClipboardSyncBridge.imageAlreadyPushed("a".repeat(64), "b".repeat(64)))

        val source = RepoFiles.file("src/main/java/com/kingzcheung/xime/clipboard/sync/ClipboardSyncBridge.kt")
            .readText()
            .replace("\r\n", "\n")
        val push = source.substringAfter("private suspend fun pushLocalImage(")
            .substringBefore("private suspend fun pullRemote()")
        assertTrue(push.indexOf("imageAlreadyPushed(") < push.indexOf("readImageFileBounded("))
        assertTrue(push.contains("ClipboardManager.SYNC_IMAGE_HARD_MAX_BYTES"))
        assertFalse(push.contains("file.readBytes()"))
    }

    @Test
    fun `upload and import share the configured absolute cap`() {
        val megabytes = com.kingzcheung.xime.settings.SettingsPreferences.CLIPBOARD_IMAGE_MAX_MB_RANGE.last
        assertEquals(megabytes * 1024L * 1024L, ClipboardManager.SYNC_IMAGE_HARD_MAX_BYTES)
    }
}

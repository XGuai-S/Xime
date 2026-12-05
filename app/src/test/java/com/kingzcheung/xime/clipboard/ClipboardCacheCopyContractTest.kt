package com.kingzcheung.xime.clipboard

import com.kingzcheung.xime.RepoFiles
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 系统剪贴板图片缓存副本的契约。
 *
 * 历史缺陷：`emoji_cache` 副本用**原始文件名**落盘。不同 emoji 包里同名的 `1.png`
 * 会互相覆盖，而系统剪贴板 URI 仍指向该路径 → 粘贴出另一张图；同时该副本不在
 * 淘汰保护集内，启动清理会把仍被系统剪贴板引用的文件删掉 → 粘贴失败。
 */
class ClipboardCacheCopyContractTest {

    private val source: String = RepoFiles.file(
        "src/main/java/com/kingzcheung/xime/clipboard/ClipboardManager.kt",
    ).readText().replace("\r\n", "\n")

    @Test
    fun `cache copy is content addressed instead of using the original file name`() {
        val copyBlock = source.substringAfter("val sharedFile = if (shareCacheCopy) {")
            .substringBefore("} else {\n                imageFile")
        assertTrue("缓存副本必须按内容哈希命名", copyBlock.contains("MessageDigest.getInstance(\"SHA-256\")"))
        assertFalse("不得再用原始文件名作为缓存名", copyBlock.contains("File(cacheDir, imageFile.name)"))
    }

    @Test
    fun `startup sweep skips the copy still referenced by the system clipboard`() {
        val sweep = source.substringAfter("private fun sweepEmojiCache()")
            .substringBefore("        private val TEXT_INSERT_LIMIT")
        assertTrue("清理需读取受保护缓存路径", sweep.contains("selfClipboardCachePath"))
        assertTrue("受保护文件必须跳过", sweep.contains("continue"))
    }

    @Test
    fun `protected cache path is recorded and cleared with the clipboard image`() {
        assertTrue(
            "共享缓存副本时须登记受保护路径",
            source.contains("selfClipboardCachePath = if (shareCacheCopy) sharedFile.absolutePath else null"),
        )
        val clear = source.substringAfter("private fun clearSelfClipboardImage()")
            .substringBefore("private val database")
        assertTrue("清理剪贴板引用时同步清掉缓存保护路径", clear.contains("selfClipboardCachePath = null"))
    }
}

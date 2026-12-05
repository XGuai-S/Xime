package com.kingzcheung.xime.settings

import com.kingzcheung.xime.RepoFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 方案文件夹回写顶层真源的判定逻辑（方案 B）。
 *
 * 背景：schemes/ 被排除在三向同步外、且设备普遍禁硬链接，用户改可见
 * `/sdcard/rime/schemes/<方案>/<词典>` 不会生效。回写通道要保证：
 * - 只把「用户真改过」的文件写回顶层真源；
 * - 首次无基线时，只用「明显更新」的可见版本，避免过期镜像覆盖真源；
 * - 只认 Rime 文本配置，不碰数据库/产物/冲突备份。
 */
class RimeUserFileSyncSchemeEditTest {

    @Test
    fun `no write when visible already equals truth`() {
        assertFalse(RimeUserFileSync.schemeEditShouldWrite("h", "same", "same"))
        assertFalse(RimeUserFileSync.schemeEditShouldWrite(null, "same", "same"))
    }

    @Test
    fun `write when visible changed versus known baseline`() {
        // 基线存在：可见相对基线变了 → 写
        assertTrue(RimeUserFileSync.schemeEditShouldWrite("old", "new", "old"))
    }

    @Test
    fun `no write when visible unchanged versus baseline even if truth differs`() {
        // 基线存在但可见没变（说明是程序改了顶层，不是用户改可见）→ 不写，避免回退真源
        assertFalse(RimeUserFileSync.schemeEditShouldWrite("h", "h", "other"))
    }

    @Test
    fun `first run never writes, only records`() {
        // 无基线：只记录，不写（防过期镜像批量覆盖真源）
        assertFalse(RimeUserFileSync.schemeEditShouldWrite(null, "new", "old"))
    }

    @Test
    fun `failed scheme write retains baseline so the next sync retries`() {
        val known = "base"
        val visible = "user-edit"
        val shouldWrite = RimeUserFileSync.schemeEditShouldWrite(known, visible, "base")
        assertTrue(shouldWrite)

        val nextBaseline = RimeUserFileSync.schemeEditBaselineAfterAttempt(
            known = known,
            visHash = visible,
            topHash = "base",
            writeAttempted = true,
            writeSucceeded = false,
        )

        assertEquals("base", nextBaseline)
        assertTrue(RimeUserFileSync.schemeEditShouldWrite(nextBaseline, visible, "base"))
    }

    @Test
    fun `missing or unreadable truth retains the existing baseline`() {
        assertEquals(
            "base",
            RimeUserFileSync.schemeEditBaselineAfterAttempt(
                known = "base",
                visHash = null,
                topHash = "truth",
                writeAttempted = false,
                writeSucceeded = false,
            ),
        )
        assertEquals(
            "base",
            RimeUserFileSync.schemeEditBaselineAfterAttempt(
                known = "base",
                visHash = "user-edit",
                topHash = null,
                writeAttempted = false,
                writeSucceeded = false,
            ),
        )
    }

    @Test
    fun `successful or intentionally skipped write advances baseline`() {
        assertEquals(
            "user-edit",
            RimeUserFileSync.schemeEditBaselineAfterAttempt(
                known = "base",
                visHash = "user-edit",
                topHash = "base",
                writeAttempted = true,
                writeSucceeded = true,
            ),
        )
        assertEquals(
            "initial",
            RimeUserFileSync.schemeEditBaselineAfterAttempt(
                known = null,
                visHash = "initial",
                topHash = "truth",
                writeAttempted = false,
                writeSucceeded = true,
            ),
        )
    }

    @Test
    fun `editable file filter`() {
        assertTrue(RimeUserFileSync.isSchemeEditableFile("Flypy_char.dict.yaml"))
        assertTrue(RimeUserFileSync.isSchemeEditableFile("XGuai_flypy.schema.yaml"))
        assertTrue(RimeUserFileSync.isSchemeEditableFile("essay.txt"))
        assertFalse("用户词库数据库不参与", RimeUserFileSync.isSchemeEditableFile("Flypy.userdb"))
        assertFalse("编译产物", RimeUserFileSync.isSchemeEditableFile("x.table.bin"))
        assertFalse("全局排除名", RimeUserFileSync.isSchemeEditableFile("installation.yaml"))
        assertFalse("隐藏文件", RimeUserFileSync.isSchemeEditableFile(".hidden.yaml"))
        assertFalse("冲突备份", RimeUserFileSync.isSchemeEditableFile("foo.yaml.app-backup"))
    }

    @Test
    fun `disabled scheme baselines survive sync until scheme is removed`() {
        val baseline = mapOf(
            "schemes/Enabled/active.dict.yaml" to "active-hash",
            "schemes/Disabled/edited.dict.yaml" to "disabled-hash",
            "schemes/Removed/orphan.dict.yaml" to "orphan-hash",
        )

        assertEquals(
            mapOf("schemes/Disabled/edited.dict.yaml" to "disabled-hash"),
            RimeUserFileSync.preserveDisabledSchemeEditBaselines(
                baseline = baseline,
                enabledFolders = setOf("Enabled"),
                existingFolders = setOf("Enabled", "Disabled"),
            ),
        )
    }

    @Test
    fun `scheme folder writer uses retry-safe baseline settlement`() {
        val source = RepoFiles.file(
            "app/src/main/java/com/kingzcheung/xime/settings/RimeUserFileSync.kt",
        ).readText().replace("\r\n", "\n")
        val body = source.substringAfter("private fun syncSchemeFolderEditsToTopLevel")
            .substringBefore("private fun readBaseline")

        assertTrue(body.contains("if (visHash == null || topHash == null)"))
        assertTrue(body.contains("schemeEditBaselineAfterAttempt("))
        assertTrue(body.contains("writeSucceeded = writeSucceeded"))
        assertFalse(body.contains("next[relKey] = visHash"))
    }
}

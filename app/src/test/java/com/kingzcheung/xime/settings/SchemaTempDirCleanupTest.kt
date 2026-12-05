package com.kingzcheung.xime.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 方案临时目录残留清理 + 同步排除规则。
 *
 * 背景：schemes.tmp / schemes.old 是可见目录迁移的中间态。若不清理、又没被排除，
 * 会被当成方案目录反复同步/迁移，形成 `schemes.tmp/<方案>/schemes.tmp/…` 递归套娃
 * （真机堆到 30MB、每轮同步读失败）。这里锁定：
 * 1. purgeStaleSchemeTempDirs 只删 .tmp/.old，绝不碰真正的 schemes；
 * 2. RimeUserFileSync 不把 schemes.tmp / schemes.old 当同步对象。
 */
class SchemaTempDirCleanupTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `purge removes schemes tmp and old but keeps schemes`() {
        val rime = tmp.newFolder("rime")
        File(rime, "schemes/小鹤音形XGuai/Flypy_char.dict.yaml").apply { parentFile.mkdirs(); writeText("x") }
        File(rime, "schemes.tmp/大写数字/schemes.tmp/大写数字/x.yaml").apply { parentFile.mkdirs(); writeText("junk") }
        File(rime, "schemes.old/junk.yaml").apply { parentFile.mkdirs(); writeText("junk") }

        val removed = SchemaManager.purgeStaleSchemeTempDirs(rime)

        assertTrue("应删除 2 个临时目录", removed == 2)
        assertFalse("schemes.tmp 应被删除", File(rime, "schemes.tmp").exists())
        assertFalse("schemes.old 应被删除", File(rime, "schemes.old").exists())
        assertTrue("真正的 schemes 必须保留", File(rime, "schemes/小鹤音形XGuai/Flypy_char.dict.yaml").isFile)
    }

    @Test
    fun `purge is idempotent when nothing to clean`() {
        val rime = tmp.newFolder("rime2")
        File(rime, "schemes/A/a.yaml").apply { parentFile.mkdirs(); writeText("x") }
        assertTrue(SchemaManager.purgeStaleSchemeTempDirs(rime) == 0)
        assertTrue(File(rime, "schemes/A/a.yaml").isFile)
    }

    @Test
    fun `sync excludes schemes tmp and old directories`() {
        // isSyncable 对任何路径段命中排除目录都返回 false
        assertFalse(RimeUserFileSync.isSyncable("schemes.tmp/大写数字/x.yaml"))
        assertFalse(RimeUserFileSync.isSyncable("schemes.old/x.yaml"))
        // 正常方案文件仍同步
        assertTrue(RimeUserFileSync.isSyncable("XGuai_flypy.dict.yaml"))
    }
}

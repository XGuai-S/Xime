package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 插件配置的跨设备恢复可用性。
 *
 * 插件配置用 Android Keystore 主密钥加密，密钥绑定本机签名身份、**不随备份迁移**。
 * 覆盖安装/换机恢复时，备份包里的密文无法用本机密钥解密：旧实现直接把密文写回，
 * 配置项全部显示为空，用户误以为账号密码被「恢复丢掉了」。
 *
 * 修复后：恢复插件配置前逐项校验可解性，整份不可解则跳过并明确报告
 * （[BackupManager.RestoreFailure.PLUGIN_CONFIG]），而不是静默写坏数据。
 */
class PluginConfigRestorePortabilityTest {

    @get:Rule
    val temp = TemporaryFolder()

    /** 构造一个最小可用备份包：一个 rime 文件 + 插件配置密文。 */
    private fun archive(pluginConfigJson: String): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            zos.putNextEntry(ZipEntry("default.custom.yaml"))
            zos.write("patch:".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("_xime_backup/plugin_configs/webdav_backup.json"))
            zos.write(pluginConfigJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return bos.toByteArray()
    }

    @Test
    fun `undecryptable plugin config is skipped and reported instead of written back`() {
        // 纯 JVM 无 AndroidKeyStore，enc: 密文必然解密失败 —— 模拟跨设备/重装的密钥不匹配。
        val json = """{"username":{"t":"s","v":"enc:AAAAAAAAAAAAAAAAAAAAAA"}}"""
        val filesDir = temp.newFolder("files-undecryptable")
        var pluginConfigWritten = false
        val result = BackupManager.restoreArchiveOutcome(
            filesDir,
            prefsRestorer = { prefsName, _ -> if (prefsName == "plugin_cfg_webdav_backup") pluginConfigWritten = true },
            bytes = archive(json),
        )

        assertFalse("不可解密的插件配置不得写回", pluginConfigWritten)
        val outcome = result.getOrThrow()
        assertTrue(
            "应报告插件配置未恢复: ${outcome.failures}",
            outcome.failures.contains(BackupManager.RestoreFailure.PLUGIN_CONFIG),
        )
        // 文件本体仍应恢复成功（事务不因配置被跳过而整体失败）。
        assertTrue(File(filesDir, "rime/default.custom.yaml").isFile)
    }

    @Test
    fun `decryptable plugin config is still restored`() {
        // 明文（无 enc: 前缀）按原样可用，同设备正常恢复路径必须照常写回。
        val json = """{"username":{"t":"s","v":"plain-value"}}"""
        val filesDir = temp.newFolder("files-plain")
        var pluginConfigWritten = false
        val result = BackupManager.restoreArchiveOutcome(
            filesDir,
            prefsRestorer = { prefsName, _ -> if (prefsName == "plugin_cfg_webdav_backup") pluginConfigWritten = true },
            bytes = archive(json),
        )

        assertTrue("可解的插件配置应照常写回", pluginConfigWritten)
        // 除插件配置外，其余恢复都成功 → 无部分失败。
        assertTrue(
            "不应报插件配置失败: ${result.getOrThrow().failures}",
            !result.getOrThrow().failures.contains(BackupManager.RestoreFailure.PLUGIN_CONFIG),
        )
    }

    @Test
    fun `missing plugin config entry is not a failure`() {
        // 备份里没有插件配置条目：不应误报插件配置失败。
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            zos.putNextEntry(ZipEntry("default.custom.yaml"))
            zos.write("patch:".toByteArray())
            zos.closeEntry()
        }
        val filesDir = temp.newFolder("files-no-config")
        val result = BackupManager.restoreArchiveOutcome(filesDir, { _, _ -> }, bos.toByteArray())

        assertFalse(
            "无插件配置条目时不得报插件配置失败: ${result.getOrThrow().failures}",
            result.getOrThrow().failures.contains(BackupManager.RestoreFailure.PLUGIN_CONFIG),
        )
    }
}

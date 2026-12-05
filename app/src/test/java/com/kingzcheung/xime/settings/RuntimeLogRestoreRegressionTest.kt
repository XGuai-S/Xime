package com.kingzcheung.xime.settings

import com.kingzcheung.xime.RepoFiles
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 云端恢复失败的真机根因回归。
 *
 * librime 会在 `files/rime/logs/` 下创建 `rime.kime.INFO/ERROR/WARNING/FATAL`
 * 等**符号链接**（指向当前进程的日志文件）。备份把这些条目打进包里后，
 * 恢复事务的路径安全检查（明确拒绝符号链接，防经软链写出 filesDir）会在
 * commit 阶段抛 `恢复事务路径不能是符号链接`，而上一层只报
 * 「备份恢复文件事务未完成」，用户重试多少次都失败。
 *
 * 修复：日志目录在**备份侧排除**（不再打包），在**恢复侧跳过**（兼容旧包）。
 */
class RuntimeLogRestoreRegressionTest {

    private val exportSource: String = RepoFiles.file(
        "src/main/java/com/kingzcheung/xime/settings/RimeExportManager.kt",
    ).readText().replace("\r\n", "\n")

    private val backupSource: String = RepoFiles.file(
        "src/main/java/com/kingzcheung/xime/settings/BackupManager.kt",
    ).readText().replace("\r\n", "\n")

    @Test
    fun `backup skips the librime log directory`() {
        val include = exportSource.substringAfter("internal fun includeRimeEntry(")
            .substringBefore("// 顶层枚举不直接收")
        assertTrue(
            "备份必须排除 logs/（内含符号链接，恢复必失败）",
            include.contains("path == \"logs\" || path.startsWith(\"logs/\")"),
        )
    }

    @Test
    fun `restore skips runtime log entries so old archives stay restorable`() {
        // 已存在的旧备份包仍含 logs 条目：恢复侧必须丢弃而不是失败。
        assertTrue(
            "恢复侧需按条目名过滤日志目录",
            backupSource.contains("isRuntimeLogEntry(normalizedName)"),
        )
        assertTrue("需定义 RIME_LOG_DIR 常量", backupSource.contains("private const val RIME_LOG_DIR = \"logs\""))
        val helper = backupSource.substringAfter("private fun isRuntimeLogEntry(")
            .substringBefore("internal const val MAX_ARCHIVE_FILE_BYTES")
        assertTrue("目录本身也要跳过", helper.contains("normalizedName == RIME_LOG_DIR"))
        assertTrue("目录下条目也要跳过", helper.contains("startsWith(\"\$RIME_LOG_DIR/\")") || helper.contains("startsWith(\"\$RIME_LOG_DIR/\")"))
    }

    @Test
    fun `restore transaction still rejects symlinks for security`() {
        // 不能为了绕过本缺陷而放宽符号链接检查：那是防越界写的安全边界。
        val transaction = RepoFiles.file(
            "src/main/java/com/kingzcheung/xime/settings/RestoreFileTransaction.kt",
        ).readText()
        assertTrue(
            "路径安全检查必须仍然拒绝符号链接",
            transaction.contains("恢复事务路径不能是符号链接"),
        )
        assertTrue(
            "仍应逐级检查父目录",
            transaction.contains("Files.isSymbolicLink(cursor.toPath())"),
        )
    }

    @Test
    fun `transaction failures are logged with their real reason`() {
        val transaction = RepoFiles.file(
            "src/main/java/com/kingzcheung/xime/settings/RestoreFileTransaction.kt",
        ).readText()
        // 原实现 catch 后静默返回 false，上层只能报「事务未完成」，无法定位。
        assertTrue("异常必须记日志", transaction.contains("恢复事务动作失败"))
        assertTrue("提交拒绝需记录具体判据", transaction.contains("恢复提交被拒绝"))
    }
}

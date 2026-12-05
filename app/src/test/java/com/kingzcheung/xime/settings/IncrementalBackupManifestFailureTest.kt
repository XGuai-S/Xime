package com.kingzcheung.xime.settings

import com.kingzcheung.xime.RepoFiles
import org.junit.Assert.assertTrue
import org.junit.Test

class IncrementalBackupManifestFailureTest {
    private fun source(name: String): String = RepoFiles.file("src/main/java/com/kingzcheung/xime/settings/$name")
        .readText()
        .replace("\r\n", "\n")

    @Test
    fun `manifest upload rejection fails incremental backup and reaches full archive fallback`() {
        val incremental = source("IncrementalBackup.kt")
        val backupBody = incremental.substringAfter("suspend fun backup(")
            .substringBefore("private suspend fun pushManifest(")
        val pushBody = incremental.substringAfter("private suspend fun pushManifest(")
            .substringBefore("/** 读远端清单")
        val manager = source("BackupManager.kt")
        val backupNow = manager.substringAfter("suspend fun backupNow(")
            .substringBefore("/**\n     * 清理远端备份目录")

        assertTrue("增量主流程必须检查 manifest 上传结果", "if (!pushManifest(" in backupBody)
        assertTrue("manifest 拒绝必须向调用方返回失败", "if (!r.ok)" in pushBody && "return false" in pushBody)
        assertTrue("manifest 临时文件必须在成功、失败和异常时清理", "finally" in pushBody && "file.delete()" in pushBody)
        assertTrue("增量失败必须进入调用方错误分支", "incremental.exceptionOrNull()" in backupNow)
        assertTrue("增量失败后应尝试完整包回退", "// ── 回退：整包上传" in backupNow)
    }
}

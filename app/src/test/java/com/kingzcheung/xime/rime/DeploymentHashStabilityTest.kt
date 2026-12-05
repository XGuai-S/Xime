package com.kingzcheung.xime.rime

import com.kingzcheung.xime.RepoFiles
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 部署 hash 必须排除 librime 运行期状态文件。
 *
 * 真机症状：安装引导里选好方案、到设置页点「部署」成功，返回向导点「下一步」
 * 仍提示「方案已选择，但尚未部署」。
 *
 * 根因：`user.yaml` 含 `last_build_time` / `previously_selected_schema` /
 * `schema_access_time`，librime 在部署与每次切方案/选词时都会重写它。
 * 它被 `.yaml` 通配规则纳入 `computeDeploymentHash`，于是
 * `storeDeploymentHash()` 记录后 librime 立刻改动该文件 → 下次重算必然失配。
 */
class DeploymentHashStabilityTest {

    private val source: String = RepoFiles.file(
        "src/main/java/com/kingzcheung/xime/rime/RimeConfigHelper.kt",
    ).readText().replace("\r\n", "\n")

    @Test
    fun `user yaml is excluded from the deployment hash`() {
        val hashFn = source.substringAfter("private fun computeDeploymentHash(context: Context)")
            .substringBefore("private fun copyAssetsToRimeDir")
        // 顶层 yaml 通配过滤链里必须显式排除 user.yaml。
        assertTrue(
            "computeDeploymentHash 必须排除 user.yaml",
            hashFn.contains("it.name != USER_YAML_FILE"),
        )
        assertTrue("需定义 USER_YAML_FILE 常量", source.contains("private const val USER_YAML_FILE = \"user.yaml\""))
    }

    @Test
    fun `other high frequency derived files stay excluded`() {
        // 既有的两类派生词典排除不能丢（每次上屏/晋升都会改，计入会反复触发部署）。
        assertTrue(
            "word_freq 仍需排除",
            source.contains("private const val WORD_FREQ_DICT_FILE = \"word_freq.dict.yaml\""),
        )
        assertTrue(
            "auto_word 仍需排除",
            source.contains("private const val AUTO_WORD_DICT_FILE = \"auto_word.dict.yaml\""),
        )
        val hashFn = source.substringAfter("private fun computeDeploymentHash(context: Context)")
            .substringBefore("private fun copyAssetsToRimeDir")
        assertTrue(
            "词典过滤需排除这两个常量",
            hashFn.contains("it.name != WORD_FREQ_DICT_FILE") && hashFn.contains("it.name != AUTO_WORD_DICT_FILE"),
        )
    }

    @Test
    fun `genuine config changes are still hashed`() {
        // 修复不能过度排除：用户真正改的配置仍必须改变 hash 以触发重部署。
        val hashFn = source.substringAfter("private fun computeDeploymentHash(context: Context)")
            .substringBefore("private fun copyAssetsToRimeDir")
        for (marker in listOf(
            "\"default.yaml\"",
            "\"default.custom.yaml\"",
            "luaDir",
            "mergedDictFile",
        )) {
            assertTrue("$marker 仍需计入 hash", hashFn.contains(marker))
        }
        assertFalse(
            "不得把整个 yaml 通配过滤整段删除",
            !hashFn.contains("endsWith(\".yaml\")"),
        )
    }
}

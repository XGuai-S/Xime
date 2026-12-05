package com.kingzcheung.xime.rime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * default.yaml 的 schema_list 归一化比对。
 *
 * 背景：default.yaml 的 schema_list 由 app 运行时按用户启用方案写入，与 assets 默认版
 * 必然不同。若按原样比对，每次开机把用户版覆盖回 assets 版、app 又写回用户版 →
 * 文件反复变化 → 部署 hash 反复失配 → 每次开机重复增量部署（「开机要等一会才能打字」）。
 * 因此比对时忽略 schema_list 段与空行。
 */
class DefaultYamlSchemaListNormalizeTest {

    private val asset = """
        # Rime default settings
        config_version: "0.40"

        schema_list:
          - schema: wubi86_pinyin
          - schema: wubi86
          - schema: pinyin_simp
          - schema: english

        switcher:
          caption: "方案选单"
    """.trimIndent()

    private val device = """
        # Rime default settings
        config_version: "0.40"

        schema_list:

          - schema: XGuai_flypy

          - schema: wubi86

          - schema: handwriting

        switcher:

          caption: "方案选单"
    """.trimIndent()

    @Test
    fun `different schema_list is ignored`() {
        // schema_list 内容不同、空行不同，但其它配置一致 → 归一化后相等
        assertEquals(
            RimeConfigHelper.normalizeDefaultYamlForCompare(asset),
            RimeConfigHelper.normalizeDefaultYamlForCompare(device),
        )
    }

    @Test
    fun `real config change is detected`() {
        // 其它配置真的变了（新增一个顶层键）→ 归一化后不相等，应触发覆盖
        val changed = device.replace("switcher:", "some_new_key: true\n\nswitcher:")
        assertFalse(
            RimeConfigHelper.normalizeDefaultYamlForCompare(asset) ==
                RimeConfigHelper.normalizeDefaultYamlForCompare(changed),
        )
    }

    @Test
    fun `schema_list lines are stripped entirely`() {
        val normalized = RimeConfigHelper.normalizeDefaultYamlForCompare(asset)
        assertTrue("不应残留任何 schema 行", normalized.none { it.contains("schema:") })
        assertTrue("不应残留 schema_list 键", normalized.none { it.startsWith("schema_list:") })
        assertTrue("其它顶层键应保留", normalized.any { it.startsWith("switcher:") })
    }
}

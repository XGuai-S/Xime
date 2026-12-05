package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 新词必须按「取码规则」收录，不用本次实际按键码。
 *
 * 现象（用户反馈）：想造「邪修」（邪 xpye / 修 xqrp），按规则 2 字各取前 2 码
 * 应得 xpxq，但词库里却是 yexp——那是用户实际敲的简码/前缀码被当成了造词码，
 * 导致按规则码 xpxq 打时搜不到、词挂在错编码上。
 *
 * 修法：新词收录用 schemeCodes（取码规则码），不再用 freqCode（实际按键码）。
 */
class AutoWordCodeByRuleTest {

    @Test
    fun `scheme code index composes two-char word from leading two codes`() {
        // 单字满四码：邪=xpye、修=xqrp → 2 字词各取前 2 码 → xpxq
        val charCodes = mapOf(
            "邪" to listOf("xpye"),
            "修" to listOf("xqrp"),
        )
        assertEquals(listOf("xpxq"), SchemeCodeIndex.composeCodes("邪修", charCodes))
    }

    @Test
    fun `new word is recorded by scheme codes not by typed code`() {
        val source = com.kingzcheung.xime.RepoFiles.mainKotlinSources
            .single { it.name == "XimeInputMethodService.kt" }
            .readText()
            .replace("\r\n", "\n")
        val method = source
            .substringAfter("private fun recordWordFrequencyLocked(")
            .substringBefore("private fun canonicalCodeOf(")
        val newWordBranch = method.substringAfter("// 新词按**取码规则**收录")
            .substringBefore("            }")
        assertTrue(
            "新词收录必须用取码规则码 codes",
            newWordBranch.contains("codes,") && newWordBranch.contains("preferCode = actualCode"),
        )
        assertTrue(
            "新词不得再按实际按键码 single(actualCode) 收录",
            !newWordBranch.contains("listOf(actualCode)"),
        )
    }
}

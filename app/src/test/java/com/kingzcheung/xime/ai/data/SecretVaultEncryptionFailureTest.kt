package com.kingzcheung.xime.ai.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 凭据加密失败不得退化为「删除密钥」。
 *
 * 缺陷：saveSecretsFromSettings 用 encodeOrNull 把加密异常变成 null，
 * 而 SharedPreferencesKeyValueStore.putEntries 把 null 解释为 remove；
 * 调用方随后剥离明文持久化，重启后密钥永久丢失。
 * 修法：区分「用户清空」（plain 为空 → 删除）与「加密失败」（plain 非空但
 * 加密异常 → 跳过该键，保留原密文）。
 */
class SecretVaultEncryptionFailureTest {

    /** 可控失败 cipher：首次加密成功，enabled=false 后所有加密抛异常。 */
    private class ToggleCipher : SecretCipher {
        @Volatile
        var canEncrypt = true
        private val delegate = JvmAesGcmCipher()

        override fun encrypt(plainText: String): String {
            if (!canEncrypt) throw IllegalStateException("keystore temporarily unavailable")
            return delegate.encrypt(plainText)
        }

        override fun decrypt(cipherText: String): String = delegate.decrypt(cipherText)
    }

    @Test
    fun `加密失败时保留原密文不清空`() {
        val cipher = ToggleCipher()
        val vault = SecretVault.inMemory(cipher)

        // 先成功写入一个密钥
        vault.putSecret(SecretVault.KEY_LLM_API_KEY, "sk-original-*****")
        val originalCipher = vault.getRawCiphertext(SecretVault.KEY_LLM_API_KEY)
        assertTrue("预置密文应存在", !originalCipher.isNullOrEmpty())

        // 加密暂时失败时保存设置：新值是另一个非空密钥
        cipher.canEncrypt = false
        val settings = AppSettings().copy(
            llmConfig = AppSettings().llmConfig.copy(apiKey = "sk-replacement-*****")
        )
        vault.saveSecretsFromSettings(settings)

        // 原密文必须保留，不能被删除或覆盖
        assertEquals(originalCipher, vault.getRawCiphertext(SecretVault.KEY_LLM_API_KEY))
    }

    @Test
    fun `用户明确清空仍删除密钥`() {
        val vault = SecretVault.inMemory(ToggleCipher())
        vault.putSecret(SecretVault.KEY_STT_API_KEY, "sk-to-clear")

        // 明文为空 = 用户主动清空，应删除
        val settings = AppSettings().copy(
            sttConfig = AppSettings().sttConfig.copy(apiKey = "")
        )
        vault.saveSecretsFromSettings(settings)

        assertEquals(null, vault.getRawCiphertext(SecretVault.KEY_STT_API_KEY))
    }
}

package com.kingzcheung.xime.clipboard

import com.kingzcheung.xime.ai.privacy.LocalPiiRedactor

/**
 * 剪贴板内容级敏感识别（P1-3）。
 *
 * ## 为什么需要
 *
 * 采集入口原先只看 `ClipDescription.extras` 里的 `IS_SENSITIVE` 标记——那是**密码管理器
 * 主动打的标签**。用户从普通应用（记事本、微信、网页）复制银行卡号、明文密码、API key、
 * 身份证号时，没有任何标记，于是照常入库 → 进备份 zip（明文）→ 推云同步。
 *
 * ## 做法
 *
 * 复用 AI 截图链路已有的 [LocalPiiRedactor]：它带 Luhn 校验（银行卡）、GB 11643 校验位
 * （身份证）、Gitleaks API key 正则、密码上下文正则，误报率远低于裸正则。
 *
 * 命中「高风险凭据」（`category.restorable == false`：密码、验证码、证件号、银行卡、密钥）
 * 的文本标记为敏感条目：**仍然入库**（用户复制完要能粘回去），但
 * 排除在备份与云同步之外——这是用户真正在意的外泄面。
 *
 * ## 边界
 *
 * - 只判高风险类别；手机号/邮箱/地址这类可还原类别不拦（否则正常复制通讯录也会被标敏感）
 * - 识别是启发式，漏判仍可能发生；这里只降低面，不承诺 100%
 * - 纯本地计算，无网络、无落盘
 */
internal object ClipboardSensitivity {

    /** 覆盖本地剪贴板单条入库上限；更长文本无法完整扫描时按敏感处理。 */
    internal const val MAX_FULL_SCAN_CHARS = 100_000

    /**
     * 文本是否含高风险凭据（密码/验证码/证件号/银行卡/密钥）。
     *
     * @return true = 应标记为敏感条目
     */
    fun containsHighRiskCredential(text: String): Boolean {
        if (text.isBlank()) return false
        // 超出本机可存储文本长度时由上述 fail-closed 兜底。
        if (text.length > MAX_FULL_SCAN_CHARS) return true
        return try {
            LocalPiiRedactor.containsHighRiskCredentials(text)
        } catch (_: Throwable) {
            // 识别本身出错时也按敏感处理：条目仍可本机粘贴，但不外发。
            true
        }
    }
}

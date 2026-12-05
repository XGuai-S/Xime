package com.kingzcheung.xime.clipboard.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ClipboardDao {

    /**
     * 剪贴板列表：按时间倒序取出，面板顺序由
     * [com.kingzcheung.xime.clipboard.ClipboardManager] 再做一次「最新一条置顶显示」的重排。
     *
     * 为什么排序不写在 SQL 里：面板要的规则是「刚复制的那一条永远第一，置顶卡片紧随其后」，
     * SQL 表达不了「仅第一条特殊」。放在内存层做，既能保证并列时按 timestamp 稳定，
     * 也不会让其他消费方（同步、导出）拿到被特化的顺序。
     */
    @Query("SELECT * FROM clipboard_entries WHERE isQuickSend = 0 ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<ClipboardEntry>>

    /** 逻辑备份只读普通历史和快捷发送，不读取临时验证码。 */
    @Query("SELECT * FROM clipboard_entries WHERE type IN ('text', 'image') ORDER BY timestamp DESC, id DESC LIMIT 20001")
    suspend fun backupEntries(): List<ClipboardEntry>

    /**
     * 存量重扫用：取最近 [limit] 条普通文本，供重新判定敏感类型。
     *
     * 加 LIMIT 是必要的：条目上限 [com.kingzcheung.xime.clipboard.ClipboardManager.MAX_ITEMS]
     * 是 1000，全表扫描 + 每条跑一遍正则会在每次启动时产生可观的 CPU 开销；
     * 而真正需要补标的是「最近复制过的敏感内容」——太旧的条目用户早已不关心，
     * 且它们本来就会被 trim 淘汰。取最近 200 条覆盖绝大多数实际场景。
     */
    @Query("SELECT id, text FROM clipboard_entries WHERE type = 'text' ORDER BY timestamp DESC LIMIT :limit")
    suspend fun textEntriesForRescan(limit: Int): List<ClipboardEntry>

    /**
     * 把已存在条目改判为敏感类型（存量迁移用）。
     * @return 实际更新的行数（0 = 该行已不是 text 或已被删除）
     */
    @Query("UPDATE clipboard_entries SET type = 'sensitive' WHERE id = :id AND type = 'text'")
    suspend fun markSensitive(id: Long): Int

    /** 恢复仅插入缺失内容，不复活、裁剪、清库或覆盖本地编码/状态。 */
    @Transaction
    suspend fun mergeBackup(entries: List<ClipboardEntry>) {
        entries.forEach { entry ->
            if (entry.type == ClipboardEntry.TYPE_OTP) return@forEach
            val existing = when {
                entry.isQuickSend -> findQuickSendByTextAndCode(entry.text, entry.code)
                entry.type == ClipboardEntry.TYPE_IMAGE -> findImageByHash(entry.imageHash)
                entry.type == ClipboardEntry.TYPE_TEXT -> findByText(entry.text)
                else -> return@forEach
            }
            if (existing == null) insert(entry.copy(id = 0))
        }
    }

    @Query("SELECT * FROM clipboard_entries WHERE isQuickSend = 1 ORDER BY timestamp DESC, id DESC")
    fun observeQuickSend(): Flow<List<ClipboardEntry>>

    @Query("SELECT * FROM clipboard_entries WHERE text = :text AND isQuickSend = 0 AND type = 'text' LIMIT 1")
    suspend fun findByText(text: String): ClipboardEntry?

    /**
     * 采集去重用的查询：**不限定 type**。
     *
     * 高风险凭据（密码/证件号/银行卡/密钥）入库时被标成 [ClipboardEntry.TYPE_SENSITIVE]，
     * 而 [findByText] 只认 `type = 'text'`，于是同一段密码每复制一次就新插一行，
     * 既绕过 [upsertAndTrim] 的去重/复活，也会把敏感明文在库里堆成多份。
     */
    @Query("SELECT * FROM clipboard_entries WHERE text = :text AND isQuickSend = 0 LIMIT 1")
    suspend fun findAnyTextEntry(text: String): ClipboardEntry?

    @Query("SELECT * FROM clipboard_entries WHERE text = :text AND isQuickSend = 1 LIMIT 1")
    suspend fun findQuickSendByText(text: String): ClipboardEntry?

    /** 完整备份允许同文异码，仅合并相同的快捷发送定义。 */
    @Query("SELECT * FROM clipboard_entries WHERE text = :text AND code = :code AND isQuickSend = 1 AND type = 'text' LIMIT 1")
    suspend fun findQuickSendByTextAndCode(text: String, code: String): ClipboardEntry?

    @Query("SELECT * FROM clipboard_entries WHERE text = :text AND type = 'otp' AND isQuickSend = 0 LIMIT 1")
    suspend fun findOtpByText(text: String): ClipboardEntry?

    @Query("DELETE FROM clipboard_entries WHERE type = 'otp' AND (timestamp <= 0 OR timestamp <= :cutoff OR timestamp > :now)")
    suspend fun deleteExpiredOtp(cutoff: Long, now: Long)

    @Query("DELETE FROM clipboard_entries WHERE type = 'otp' AND id NOT IN (SELECT id FROM clipboard_entries WHERE type = 'otp' ORDER BY timestamp DESC, id DESC LIMIT 5)")
    suspend fun trimOtp()

    /** 验证码独立去重，不刷新重复通知的捕获时间，也不占用普通历史配额。 */
    @Transaction
    suspend fun upsertOtp(text: String, capturedAt: Long): Long {
        val existing = findOtpByText(text)
        if (existing != null && existing.timestamp >= capturedAt) return existing.id
        val id = insert(
            ClipboardEntry(
                id = existing?.id ?: 0,
                text = text,
                timestamp = capturedAt,
                type = ClipboardEntry.TYPE_OTP,
            )
        )
        trimOtp()
        return id
    }

    /** 图片条目按内容 hash 去重（仅剪贴板，不含快捷发送）。 */
    @Query("SELECT * FROM clipboard_entries WHERE imageHash = :hash AND isQuickSend = 0 LIMIT 1")
    suspend fun findImageByHash(hash: String): ClipboardEntry?

    /** 删除前取条目（图片条目需据此回收磁盘文件）。 */
    @Query("SELECT * FROM clipboard_entries WHERE id IN (:ids)")
    suspend fun findByIds(ids: List<Long>): List<ClipboardEntry>

    /** 全部图片条目（含置顶），用于清空/孤儿清理/配额统计。 */
    @Query("SELECT * FROM clipboard_entries WHERE isQuickSend = 0 AND type = 'image'")
    suspend fun allImages(): List<ClipboardEntry>

    /** 图片条目总数（配额上限判定）。 */
    @Query("SELECT COUNT(*) FROM clipboard_entries WHERE isQuickSend = 0 AND type = 'image'")
    suspend fun countImages(): Int

    /** 图片占用总字节（配额上限判定）。 */
    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM clipboard_entries WHERE isQuickSend = 0 AND type = 'image'")
    suspend fun totalImageBytes(): Long

    /** 尚未消费的图片路径集合（孤儿清理时保护"刚复制还没用"的文件）。 */
    @Query("SELECT imagePath FROM clipboard_entries WHERE type = 'image' AND imagePath <> ''")
    suspend fun allImagePaths(): List<String>

    @Query("SELECT * FROM clipboard_entries WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): ClipboardEntry?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: ClipboardEntry): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<ClipboardEntry>)

    @Query("UPDATE clipboard_entries SET timestamp = :timestamp WHERE id = :id")
    suspend fun updateTimestamp(id: Long, timestamp: Long)

    @Query("DELETE FROM clipboard_entries WHERE isQuickSend = 0 AND id = :id")
    suspend fun deleteClipboardById(id: Long)

    @Query("DELETE FROM clipboard_entries WHERE isQuickSend = 1 AND id = :id")
    suspend fun deleteQuickSendById(id: Long)

    @Query("DELETE FROM clipboard_entries WHERE isQuickSend = 0 AND id IN (:ids)")
    suspend fun deleteClipboardByIds(ids: List<Long>)

    @Query("DELETE FROM clipboard_entries WHERE isQuickSend = 0")
    suspend fun clearAllClipboard()

    @Query("DELETE FROM clipboard_entries WHERE isPinned = 0")
    suspend fun clearUnpinned()

    @Query("SELECT COUNT(*) FROM clipboard_entries WHERE isPinned = 0 AND type <> 'otp'")
    suspend fun countUnpinned(): Int

    @Query("DELETE FROM clipboard_entries WHERE isPinned = 0 AND type <> 'otp' AND id IN (SELECT id FROM clipboard_entries WHERE isPinned = 0 AND type <> 'otp' ORDER BY timestamp ASC LIMIT :limit)")
    suspend fun trimUnpinned(limit: Int)

    /** 淘汰最旧的非置顶图片条目（置顶图片永不自动淘汰）。 */
    @Query(
        "DELETE FROM clipboard_entries WHERE type = 'image' AND isQuickSend = 0 AND isPinned = 0 " +
            "AND id IN (SELECT id FROM clipboard_entries WHERE type = 'image' AND isQuickSend = 0 " +
            "AND isPinned = 0 ORDER BY timestamp ASC LIMIT :limit)"
    )
    suspend fun trimImages(limit: Int)

    /** 淘汰指定图片条目（配额超限时按 [ClipboardManager] 计算出的候选逐个删除）。 */
    @Query("DELETE FROM clipboard_entries WHERE isQuickSend = 0 AND id IN (:ids)")
    suspend fun deleteImageByIds(ids: List<Long>)

    @Query("DELETE FROM clipboard_entries WHERE isQuickSend = 1 AND id IN (SELECT id FROM clipboard_entries WHERE isQuickSend = 1 ORDER BY timestamp ASC LIMIT :limit)")
    suspend fun trimQuickSend(limit: Int)

    @Query("UPDATE clipboard_entries SET text = :text, timestamp = :now WHERE id = :id")
    suspend fun updateText(id: Long, text: String, now: Long)

    @Query("UPDATE clipboard_entries SET text = :text, code = :code, timestamp = :now WHERE id = :id")
    suspend fun updateQuickSendItem(id: Long, text: String, code: String, now: Long)

    /** 置顶开关（仅剪贴板条目）：置顶项永不被数量/容量淘汰，且在面板里排最前。 */
    @Query("UPDATE clipboard_entries SET isPinned = :pinned WHERE id = :id AND isQuickSend = 0 AND type <> 'otp'")
    suspend fun setPinned(id: Long, pinned: Boolean)

    @Query("UPDATE clipboard_entries SET consumed = 1 WHERE id = :id")
    suspend fun markConsumed(id: Long)

    /**
     * 去重命中时的「复活」更新：刷新时间戳 **并把 consumed 复位为 0**。
     *
     * 为什么需要：`consumed` 表示「这一条已经被上屏消费过」，候选栏只显示未消费项
     * （getRecentItems 里 filter !consumed）。旧实现去重命中只 updateTimestamp，
     * `consumed` 永远停在 1 —— 用户从任意 App **再次复制同一段文本**时，面板里能看到
     * 也能排到最前，但候选栏永远不会再提示，日志还全绿（走的是成功的 updateTimestamp
     * 分支），极难定位。图片条目同理（markConsumedById 之后同一张图再复制仍带 consumed）。
     */
    @Query("UPDATE clipboard_entries SET timestamp = :timestamp, consumed = 0 WHERE id = :id AND type <> 'otp'")
    suspend fun revive(id: Long, timestamp: Long)

    @Query("DELETE FROM clipboard_entries")
    suspend fun deleteAll()

    @Transaction
    /**
     * 文本入库（按文本去重）并裁剪超额条目。
     *
     * @return 该文本对应的行 id（复活返回既有 id，插入返回新行号）。
     *
     * 旧实现返回 Unit，调用方（[com.kingzcheung.xime.clipboard.ClipboardManager.addItem]）
     * 只能构造一个 `id = 0` 的假 ClipboardItem 向外发射。`clipboardChanged` 的消费方
     * （剪贴板同步推送、插件、消费标记）拿到 id=0 后，任何按 id 回查/回写/去重的逻辑
     * 都静默失效——与 revive 注释里记录过的「consumed 永远停在 1、日志全绿」同类。
     */
    suspend fun upsertAndTrim(
        text: String,
        now: Long,
        maxItems: Int,
        type: String = ClipboardEntry.TYPE_TEXT,
    ): Long {
        // 用不限定 type 的查询：敏感条目（TYPE_SENSITIVE）也要参与去重与复活，
        // 否则同一段密码每复制一次就新插一行。
        val existing = findAnyTextEntry(text)
        if (existing != null) {
            // 复活而不是单纯刷新时间：同一内容再次复制要重新进候选栏（见 revive 注释）
            revive(existing.id, now)
            // 存量漏标或规则升级后，命中旧普通文本行时发现新内容是敏感凭据，
            // 必须就地升级为 sensitive，否则备份仍会导出明文。只升不降，且不碰 OTP。
            if (type == ClipboardEntry.TYPE_SENSITIVE && existing.type == ClipboardEntry.TYPE_TEXT) {
                markSensitive(existing.id)
            }
            return existing.id
        }
        val newId = insert(ClipboardEntry(text = text, timestamp = now, type = type))
        val unpinned = countUnpinned()
        if (unpinned > maxItems) {
            trimUnpinned(unpinned - maxItems)
        }
        return newId
    }

    /**
     * 图片条目写入（按 [ClipboardEntry.imageHash] 去重）。
     * 数量/容量收敛统一交给 [com.kingzcheung.xime.clipboard.ClipboardManager]
     * 的配额收敛（带保护集）：这里不自行淘汰，否则可能删掉“系统剪贴板仍指向”
     * 这张受保护图，该行文件随后被孤儿清理误删，另一应用粘贴即失败。
     */
    @Transaction
    suspend fun upsertImage(entry: ClipboardEntry) {
        val existing = findImageByHash(entry.imageHash)
        if (existing != null) {
            // 同一张图再次复制同样要复活（consumed 复位），与文本路径一致
            revive(existing.id, entry.timestamp)
        } else {
            insert(entry)
        }
    }

    @Transaction
    suspend fun addQuickSend(sourceId: Long, now: Long, maxQuickSend: Int) {
        val source = findById(sourceId) ?: return
        if (source.type == ClipboardEntry.TYPE_OTP) return
        // 敏感条目不得提升为快捷发送：原来这里硬编码默认 type=TEXT，
        // 会把 TYPE_SENSITIVE 洗成普通文本 → backupEntries() 的 IN('text','image')
        // 立刻收录它 → 进明文备份 zip、上传云端、还给插件读。
        // 用户恰恰最想把「常用密码/卡号」设成快捷，这条路径必须堵死。
        if (source.type == ClipboardEntry.TYPE_SENSITIVE) {
            com.kingzcheung.xime.util.FileLogger.w(
                "ClipboardDao", "拒绝把敏感条目设为快捷发送"
            )
            return
        }
        val existing = findQuickSendByText(source.text)
        if (existing != null) {
            updateTimestamp(existing.id, now)
        } else {
            insert(
                ClipboardEntry(
                    text = source.text,
                    timestamp = now,
                    isPinned = true,
                    isQuickSend = true,
                    // 显式带上类型：默认值会把来源类型丢掉
                    type = source.type,
                )
            )
        }
        val count = countQuickSend()
        if (count > maxQuickSend) {
            trimQuickSend(count - maxQuickSend)
        }
    }

    @Query("SELECT COUNT(*) FROM clipboard_entries WHERE isQuickSend = 1")
    suspend fun countQuickSend(): Int

    @Transaction
    suspend fun insertQuickSend(text: String, code: String, now: Long, maxQuickSend: Int) {
        val existing = findQuickSendByText(text)
        if (existing != null) {
            updateQuickSendItem(existing.id, text, code, now)
        } else {
            insert(
                ClipboardEntry(
                    text = text,
                    code = code,
                    timestamp = now,
                    isPinned = true,
                    isQuickSend = true
                )
            )
        }
        val count = countQuickSend()
        if (count > maxQuickSend) {
            trimQuickSend(count - maxQuickSend)
        }
    }
}

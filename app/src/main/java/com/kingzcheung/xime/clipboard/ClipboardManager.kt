package com.kingzcheung.xime.clipboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ContentResolver
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import com.kingzcheung.xime.clipboard.db.ClipboardDatabase
import com.kingzcheung.xime.clipboard.db.ClipboardEntry
import com.kingzcheung.xime.plugin.core.api.ClipboardProfile
import com.kingzcheung.xime.service.otp.OtpCollector
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileInputStream
import android.content.ClipboardManager as AndroidClipboardManager

data class ClipboardItem(
    val id: Long = 0,
    val text: String,
    /** 快捷发送触发编码（如 dh），空 = 仅内容命中不参与编码匹配。 */
    val code: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val isPinned: Boolean = false,
    val isQuickSend: Boolean = false,
    val consumed: Boolean = false,
    /** 条目类型：[ClipboardEntry.TYPE_TEXT] / [ClipboardEntry.TYPE_IMAGE]（图片条目 text 为空串）。 */
    val type: String = ClipboardEntry.TYPE_TEXT,
    /** 图片文件在 `files/` 下的相对路径（如 `clipboard_images/<sha256>.png`）。 */
    val imagePath: String = "",
    /** 图片内容 SHA-256（去重键）。 */
    val imageHash: String = "",
    val mimeType: String = "",
    val sizeBytes: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
) {
    val isImage: Boolean get() = type == ClipboardEntry.TYPE_IMAGE
    val isOtp: Boolean get() = type == ClipboardEntry.TYPE_OTP
}

/** 图片占用快照（剪贴板设置页"已用空间"用）。 */
data class ImageUsage(
    val count: Int = 0,
    val bytes: Long = 0,
    val fileBytes: Long = 0,
)

class ClipboardManager private constructor(private val context: Context) {

    companion object {
        private const val TAG = "ClipboardManager"
        private const val MAX_ITEMS = 1000

        /** 存量敏感重扫的条目上限（见 rescanLegacySensitiveEntries）。 */
        private const val RESCAN_LIMIT = 200
        private const val MAX_QUICK_SEND_ITEMS = 2000
        private const val PREFS_NAME = "clipboard_prefs"
        private const val KEY_CLIPBOARD_ITEMS = "clipboard_items"
        private const val KEY_QUICK_SEND_ITEMS = "quick_send_items"

        /** 拒收提示（图片过大/尺寸过大）的去重窗口，避免连续复制时连环弹 Toast。 */
        private const val REJECT_TOAST_INTERVAL_MS = 10_000L

        /**
         * 孤儿图片文件清理的采集间隔（每 N 次图片入库顺带整目录扫描一次）。
         *
         * 孤儿文件只可能由「删行后进程被杀」「落盘后入库前崩溃」这类异常中断产生，
         * 不需要每次采集都遍历整个 `files/clipboard_images/` 目录。
         */
        private const val ORPHAN_SWEEP_INTERVAL = 20

        /** emoji_cache 保留时长（7 天）。 */
        private const val EMOJI_CACHE_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

        /** emoji_cache 总量上限（64MB）。 */
        private const val EMOJI_CACHE_MAX_BYTES = 64L * 1024 * 1024

        /** 图片同步发送与接收共用的绝对上限 = 设置允许的最大单张（1–20MB 的最大值）。 */
        internal val SYNC_IMAGE_HARD_MAX_BYTES: Long =
            SettingsPreferences.CLIPBOARD_IMAGE_MAX_MB_RANGE.last * 1024L * 1024L

        @Volatile
        private var instance: ClipboardManager? = null

        fun getInstance(context: Context): ClipboardManager {
            return instance ?: synchronized(this) {
                instance ?: ClipboardManager(context.applicationContext).also { instance = it }
            }
        }
    }

    private val androidClipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as AndroidClipboardManager

    /** 图片文件存储（内容寻址：`files/clipboard_images/<sha256>.<ext>`）。 */
    private val imageStore = ClipboardImageStore(ClipboardImageStore.rootDirOf(context.filesDir))

    /** 图片落盘/入库/配额收敛互斥：避免并发采集时孤儿清理误删刚写入的文件。 */
    private val imageMutex = ClipboardImageStore.mutationMutex

    /** 文本入库的「查重 + 插入」串行化锁（见 addItem）。 */
    private val textWriteMutex = Mutex()

    /** `cacheDir/emoji_cache` 的保留时长与总量上限（启动自检按双阈值回收）。 */
    private fun sweepEmojiCache() {
        val dir = File(context.cacheDir, "emoji_cache")
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        if (files.isEmpty()) return
        // 系统剪贴板仍指向的缓存副本不能删：删掉后粘贴方拿到失效 URI，表现为「粘贴失败」。
        val protectedCache = selfClipboardCachePath
        val now = System.currentTimeMillis()
        var total = files.sumOf { it.length() }
        var removed = 0
        val ordered = files.sortedBy { it.lastModified() }
        for (file in ordered) {
            if (protectedCache != null && file.absolutePath == protectedCache) continue
            val expired = now - file.lastModified() > EMOJI_CACHE_MAX_AGE_MS
            if (!expired && total <= EMOJI_CACHE_MAX_BYTES) break
            val length = file.length()
            if (file.delete()) {
                total -= length
                removed++
            }
        }
        if (removed > 0) Log.i(TAG, "Emoji cache swept: removed=$removed remainBytes=$total")
    }

    /** 距上次孤儿清理的图片入库次数（须在 [imageMutex] 内读写）。 */
    private var capturesSinceOrphanSweep = 0

    /** 拒收提示需在主线程弹 Toast。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 上次拒收提示时间（[REJECT_TOAST_INTERVAL_MS] 去重；采集在 IO 线程，故 volatile）。 */
    @Volatile
    private var lastRejectToastAt = 0L

    /**
     * 当前系统剪贴板仍指向的"本应用图片"相对路径：淘汰时豁免，
     * 否则粘贴方后续读取会因文件已删而失败。由 [copyImageToSystemClipboard] 写入，
     * 剪贴板变为其它内容时清空。
     */
    @Volatile
    private var selfClipboardImagePath: String? = null

    /** 系统剪贴板当前指向的 `emoji_cache` 副本绝对路径；启动清理必须跳过它。 */
    @Volatile
    private var selfClipboardCachePath: String? = null

    private val clipboardListener = AndroidClipboardManager.OnPrimaryClipChangedListener {
        // 回调即代表剪贴板变了；即使随后因后台限制读不到内容，这个事实也要留给补采用。
        clipboardChangedSinceRecord = true
        readClipboard()
    }

    /**
     * 本应用刚写回系统剪贴板的**文本**（用于抑制自我采集）。
     *
     * 为什么需要它：点选剪贴板条目上屏时会把该内容写回系统剪贴板（让用户能在别处粘贴），
     * 这会让 OnPrimaryClipChangedListener 立刻回调、把**刚点过的同一条内容**当成新内容重新
     * 入库（upsertAndTrim 生成新 id），候选栏于是又把它显示出来——用户看到的「反复出现」。
     *
     * 写入前设置此值，readClipboard 读到相同文本就直接丢弃并清空标记。
     */
    @Volatile
    private var selfWrittenText: String? = null

    /**
     * 自写文本的抑制截止时刻（[SystemClock.uptimeMillis]，0 = 无）。
     *
     * 与 [selfWrittenText] 成对使用：命中一次**不**清标记，窗口期内同一文本的每次读取都跳过。
     * 一次写入会被读到不止一次（ROM 连发回调 + 紧随其后的补采），一次性标记会被第二次读
     * 吃掉，于是刚上屏的行被 revive 复活、候选栏又显示出来（用户 2026-11 反复反馈）。
     * 判定见 [ClipboardSelfWritePolicy.shouldSuppressClipCapture]。
     */
    @Volatile
    private var selfWrittenUntilMs: Long = 0L

    /** 单条文本剪贴板入库上限（字符）。超长内容（日志/JSON）不入库。 */
    private val MAX_TEXT_CHARS = ClipboardSensitivity.MAX_FULL_SCAN_CHARS

    /**
     * 本次 [readClipboard] 的触发来源。
     *
     * 系统剪贴板监听回调 = 用户真的复制了东西，应当「复活」同文本条目（重置 consumed、
     * 刷新时间戳），让它重新进候选栏。
     *
     * [PROBE] = [captureCurrentClipboardNow] 在键盘弹出时补采，目的是捡回「复制时本进程
     * 没有焦点、primaryClip 返回 null」而漏掉的内容。它读到的大多是**早就入过库的旧内容**，
     * 若也走复活路径，就变成「每次弹出键盘都把上次那条重新激活一遍」——用户看到的是
     * 复制内容在候选栏反复出现（且 consumed 永远回不去 1）。
     */
    private enum class CaptureSource { LISTENER, PROBE }

    @Volatile
    private var currentCaptureSource = CaptureSource.LISTENER

    /**
     * 系统剪贴板自「上次成功记录」以来是否发生过变更。
     *
     * 由 [clipboardListener] 置位——**监听回调本身就能证明剪贴板变了**，哪怕后台限制让
     * `primaryClip` 返回 null、我们读不到内容。补采（[captureCurrentClipboardNow]）据此判断
     * 读到的是「用户刚复制、但当时读不到的新内容」还是「一直没变过的旧剪贴板」：
     * 后者绝不能再走 revive，否则每次弹出键盘都会把同一条旧内容重新激活，表现为
     * 复制内容在候选栏反复出现。
     */
    @Volatile
    private var clipboardChangedSinceRecord = false

    /**
     * 上次处理过的图片剪贴板 URI（字符串形式）。
     *
     * 图片没有「已入库列表」可按内容廉价比对（要读盘 + 算 hash），而补采每次键盘弹出都会
     * 命中同一份系统剪贴板。用原样 URI 做最外层比较：没变就连读盘都省掉。
     */
    @Volatile
    private var lastSeenImageUri: String? = null

    /**
     * 采集系统剪贴板。
     *
     * 文本分支与旧行为一致（text → uri 字符串 → intent）；图片分支（[ClipData] 声明图片 MIME
     * 且带 uri）改为读取字节落盘为图片条目——旧实现会把 `content://…` 当**文本**存进历史，
     * 属既存缺陷，本次一并修掉（读取失败/非支持类型直接跳过，不再退化成 URI 文本）。
     */
    private fun readClipboard() {
        try {
            val clipData = androidClipboardManager.primaryClip
            // 关键诊断：后台读剪贴板在 Android 10+ 会返回 null（非焦点应用）。
            // 这条日志是「复制了没进面板」唯一可定位的线索，必须写进 xime 日志文件。
            if (clipData == null) {
                // 不是错误：Android 10+ 非焦点应用读剪贴板本来就返回 null，剪贴板为空也返回 null。
                // 之前用 e() 记 ERROR，导致日志里每复制一次就刷一条「错误」，用户看到的
                // 全是假故障（2026-11-19 反馈）。降为 d：默认级别（ERROR）不落盘，
                // 排查「复制了没进面板」时把 logging.level 调到 debug 仍能拿到这条线索。
                FileLogger.d(TAG, "primaryClip=null（后台限制或剪贴板为空）")
            }
            if (clipData != null && clipData.itemCount > 0) {
                val description = clipData.description

                // 敏感剪贴板（密码管理器等）不入库，兼容旧系统同名标记。
                if (isSensitiveClip(description)) {
                    FileLogger.d(TAG, "Sensitive clip ignored")
                    clearSelfClipboardImage()
                    return
                }

                val imageUri = imageUriOf(clipData, description)
                if (imageUri != null) {
                    // 本应用自己写回的图片（FileProvider URI）：已入库，跳过采集避免重复读盘
                    if (isSelfProviderUri(imageUri)) {
                        FileLogger.d(TAG, "Self-written image clip, skip capture")
                        return
                    }
                    // 非文本剪贴板：此前写回的系统剪贴板图片保护集失效
                    clearSelfClipboardImage()
                    // 设置页关闭"收集图片"时，图片剪贴板整体跳过（文本分支不受影响）
                    if (!SettingsPreferences.isClipboardImageCaptureEnabled(context)) {
                        FileLogger.d(TAG, "Image capture disabled by settings, skip")
                        return
                    }
                    // 补采路径读到的是没变更过的旧图片剪贴板：连读盘都不必做。
                    // 旧实现会一路走到 addImage，命中同 hash 时 updateTimestamp + emit，
                    // 于是候选栏里那张图的时间戳被反复刷新、永远不过期 —— 与文本同样的
                    // 「反复出现」，代价还多出一次整图读盘与 hash 计算。
                    if (currentCaptureSource == CaptureSource.PROBE &&
                        !clipboardChangedSinceRecord &&
                        lastSeenImageUri == imageUri.toString()
                    ) {
                        FileLogger.d(TAG, "补采命中未变更的旧图片剪贴板，跳过")
                        return
                    }
                    clipboardChangedSinceRecord = false
                    lastSeenImageUri = imageUri.toString()
                    captureImage(imageUri, description)
                    return
                }

                // 非图片剪贴板：此前写入的系统剪贴板图片已不再是当前内容，保护集失效
                clearSelfClipboardImage()

                val item = clipData.getItemAt(0)
                val text = when {
                    item.text != null -> item.text.toString()
                    item.uri != null -> item.uri.toString()
                    item.intent != null -> item.intent.toUri(0)
                    else -> null
                }
                if (!text.isNullOrEmpty()) {
                    // 本应用刚写回的同一条文本：不重复入库（否则会生成新 id 被当成新内容）
                    val selfText = selfWrittenText
                    if (ClipboardSelfWritePolicy.shouldSuppressClipCapture(
                            text = text,
                            selfText = selfText,
                            nowMs = SystemClock.uptimeMillis(),
                            suppressUntilMs = selfWrittenUntilMs,
                        )
                    ) {
                        // 这条变更**已经处理过了**（就是本应用自己写回的），必须清标志：
                        // 留着它的话，下一次 onWindowShown 补采会认为「剪贴板变过」，
                        // 于是绕过「未变更旧剪贴板」的拦截，把刚上屏的那条又复活一遍 ——
                        // 表现就是「点选上屏后，候选栏里它又出现」。
                        // 注意**不清 selfWrittenText**：一次写入会被读多次（ROM 连发回调 +
                        // 补采），清掉就会被第二次读当成真实复制而 revive 复活。
                        clipboardChangedSinceRecord = false
                        FileLogger.d(
                            TAG,
                            "Self-written text clip, skip capture (src=$currentCaptureSource, len=${text.length})",
                        )
                        return
                    }
                    if (selfText != null && selfText == text) {
                        // 标记还在但窗口已过期：用户很可能真的又复制了同一段文本，
                        // 按真实复制处理（入库/复活），并清掉标记避免继续误判。
                        selfWrittenText = null
                        selfWrittenUntilMs = 0L
                        FileLogger.d(TAG, "Self-written marker expired, treat as real copy (len=${text.length})")
                    }
                    if (currentCaptureSource == CaptureSource.PROBE) {
                        recordProbeText(text)
                    } else {
                        // 监听路径：这次变更已经被如实记录，补采不必再处理它
                        clipboardChangedSinceRecord = false
                        addItem(text)
                    }
                    return
                }
            }
            // 不做兜底重试（用户约定）：延迟重试会与真实回调交错，把一次性
            // selfWrittenText 标记提前吃掉，导致自写内容被重新入库。
            FileLogger.w(TAG, "Clipboard read returned no usable item")
        } catch (e: SecurityException) {
            FileLogger.w(TAG, "Cannot read clipboard: missing permission", e)
        } catch (e: Exception) {
            FileLogger.e(TAG, "Unexpected error reading clipboard", e)
        }
    }

    /** 与公开读取共用敏感判定，旧系统也识别同名 extras；读取异常时拒收。 */
    private fun isSensitiveClip(description: ClipDescription?): Boolean =
        ClipboardPrivacy.isSensitive(description)

    /** 剪贴板图片 URI：仅接受声明图片 MIME 且首项带 uri 的 ClipData。 */
    private fun imageUriOf(clipData: ClipData, description: ClipDescription): Uri? {
        val hasImage = (0 until (description.mimeTypeCount)).any {
            description.getMimeType(it)?.startsWith("image/") == true
        }
        if (!hasImage) return null
        val uri = clipData.getItemAt(0).uri ?: return null
        return when (uri.scheme?.lowercase()) {
            ContentResolver.SCHEME_CONTENT, ContentResolver.SCHEME_FILE -> uri
            else -> null
        }
    }

    private fun isSelfProviderUri(uri: Uri): Boolean =
        uri.authority == "${context.packageName}.fileprovider"

    /**
     * 读取图片 URI 字节 → 尺寸/体积准入 → 落盘 → 入库。
     *
     * 大小限制（决策 D8：不压缩，超限直接拒收 + 提示）：阈值由设置页可配，
     * 默认单张 5MB / 最长边 4096px（[ClipboardImageStore] 常量）。
     *
     * 其它失败路径（无读取权限/文件不存在/类型不支持）一律记日志后放弃，
     * **不**回退成"把 uri 当文本"（那会污染剪贴板历史）。
     */
    private fun captureImage(uri: Uri, description: ClipDescription) {
        scope.launch {
            try {
                val limits = imageLimits()
                val mimeHint = description.getMimeType(0) ?: context.contentResolver.getType(uri)
                val read = readImageBytes(uri, limits.maxBytes)
                if (read.tooLarge) {
                    Log.w(TAG, "Clipboard image exceeds ${limits.maxBytes} bytes, rejected: $uri")
                    notifyImageRejected(ClipboardImageStore.RejectReason.TOO_LARGE_BYTES, limits)
                    return@launch
                }
                val bytes = read.bytes ?: return@launch
                if (bytes.isEmpty()) {
                    Log.w(TAG, "Clipboard image is empty: $uri")
                    return@launch
                }
                val (width, height) = decodeBounds(bytes)
                val reason = ClipboardImageStore.rejectReason(
                    sizeBytes = bytes.size.toLong(),
                    width = width,
                    height = height,
                    maxBytes = limits.maxBytes,
                )
                if (reason != null) {
                    Log.w(TAG, "Clipboard image rejected ($reason): ${bytes.size} bytes, ${width}x$height")
                    notifyImageRejected(reason, limits)
                    return@launch
                }
                val extension = ClipboardImageStore.resolveExtension(mimeHint, bytes)
                if (extension == null) {
                    Log.w(TAG, "Unsupported clipboard image type (mime=$mimeHint), skipped")
                    return@launch
                }
                addImage(bytes, extension, mimeHint, width, height, limits)
            } catch (e: SecurityException) {
                Log.w(TAG, "Cannot read clipboard image (no URI grant): $uri", e)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to capture clipboard image: $uri", e)
            }
        }
    }

    /**
     * 拒收提示：主线程弹 Toast；连续复制大图时 10s 内只提示一次，
     * 避免用户在选择图片时被连环打扰（与插件网络授权提示同策略）。
     * 文案按当前生效阈值生成（设置页可调，写死常量会与实际判定不一致）。
     */
    private fun notifyImageRejected(reason: ClipboardImageStore.RejectReason, limits: ImageLimits) {
        val message = when (reason) {
            ClipboardImageStore.RejectReason.TOO_LARGE_BYTES ->
                "图片超过 ${limits.maxBytes / 1024 / 1024}MB，未保存到剪贴板"
            ClipboardImageStore.RejectReason.TOO_LARGE_DIMENSION ->
                "图片尺寸超过 ${limits.maxEdge}px，未保存到剪贴板"
        }
        val now = System.currentTimeMillis()
        if (now - lastRejectToastAt < REJECT_TOAST_INTERVAL_MS) return
        lastRejectToastAt = now
        mainHandler.post {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    /** 图片字节读取结果。[tooLarge] 为真表示超过单张上限（提前放弃，不整包读进内存）。 */
    private class ImageReadResult(val bytes: ByteArray?, val tooLarge: Boolean = false)

    /** 读取 URI 字节，超过单张上限即提前放弃。 */
    private fun readImageBytes(uri: Uri, maxBytes: Long): ImageReadResult {
        val input = context.contentResolver.openInputStream(uri) ?: return ImageReadResult(null)
        input.use {
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val read = it.read(chunk)
                if (read <= 0) break
                buffer.write(chunk, 0, read)
                if (buffer.size().toLong() > maxBytes) {
                    return ImageReadResult(null, tooLarge = true)
                }
            }
            return ImageReadResult(buffer.toByteArray())
        }
    }

    /**
     * 图片入库（与 [addItem] 对称：落盘 + 去重 + 配额 + 事件）。
     * @return 入库条目的相对路径（`clipboard_images/<hash>.<ext>`）；同图重复入库返回已存在的路径，
     *   落盘失败/配额淘汰后缺失返回 null。调用方（本地采集）可忽略返回值。
     */
    private suspend fun addImage(
        bytes: ByteArray,
        extension: String,
        mimeHint: String?,
        width: Int,
        height: Int,
        limits: ImageLimits,
    ): String? {
        val stored = imageMutex.withLock {
            val hash = ClipboardProfile.sha256Hex(bytes)
            val mime = ClipboardImageStore.mimeForExtension(extension)
                ?: mimeHint?.takeIf { it.startsWith("image/") }
                ?: "application/octet-stream"
            val now = System.currentTimeMillis()
            val existing = dao.findImageByHash(hash)
            if (existing != null) {
                // 同图重复复制：刷新时间戳**并复位 consumed**，不重复落盘。
                // 必须用 revive 而不是 updateTimestamp：点选图片上屏时走了 markConsumedById，
                // consumed 停在 1；只更新时间戳的话 getRecentItems 的 !consumed 过滤会把它滤掉，
                // 用户再复制同一张图时表现为「复制了但候选栏不出现」（与文本路径语义对齐）。
                dao.revive(existing.id, now)
            } else {
                val relativePath = imageStore.save(bytes, hash, extension, limits.maxBytes) ?: run {
                    Log.e(TAG, "Failed to save clipboard image ($hash.$extension)")
                    return@withLock null
                }
                dao.upsertImage(
                    ClipboardEntry(
                        text = "",
                        timestamp = now,
                        type = ClipboardEntry.TYPE_IMAGE,
                        imagePath = relativePath,
                        imageHash = hash,
                        mimeType = mime,
                        sizeBytes = bytes.size.toLong(),
                        width = width,
                        height = height,
                    ),
                )
            }
            // 数量上限与容量上限：超限才全表计算淘汰，孤儿清理按周期/按需触发
            enforceImageQuotaLocked(limits, sweepOrphans = shouldSweepOrphansNow())
            // 回读入库结果（带 id；极端情况下容量超限且其余条目全受保护时可能已被淘汰）
            val row = dao.findImageByHash(hash) ?: return@withLock null
            row.imagePath to row.toClipboardItem()
        } ?: return null
        // emit 放到锁外：订阅者（同步插件）会做网络 IO，锁内 emit 等于用一把图片锁
        // 去等别人的网络往返（配合上面的 DROP_OLDEST 才彻底不阻塞）。
        _clipboardChanged.emit(stored.second)
        return stored.first
    }

    /**
     * 导入远端同步来的图片（Phase 3 / 决策 D12）。
     *
     * 与本地采集路径的**刻意差异**：
     * - **不按本机「单张最大体积」拒收**：远端设备的上限可能更大（1–20MB 可调），
     *   按本机上限拒收会表现为"同步成功但什么都没发生"；这里只用绝对上限
     *   [SYNC_IMAGE_HARD_MAX_BYTES]（设置允许的最大值）兜底。
     * - 类型以**字节魔数**为准，`dataName` 的扩展名只作兜底（远端文件名不可当凭据）。
     * - 不做最长边拒收：超限图在源设备上已按同一规则处理过，这里再拒会让两台设备行为不一致；
     *   展示侧的内存上限由 Coil 的显式解码方框保证（见 `ui/ClipboardImageRequests.kt`）。
     *
     * 入库会经 [addImage] 触发 `clipboardChanged`——同步引擎在调用本方法**之前**就把该内容
     * 记为"自写"，避免自己把自己再推一轮（见 `ClipboardSyncBridge.pullRemoteAttachment`）。
     *
     * @param dataName 远端文件名（`<sha256>.<ext>`），仅用于兜底推断类型
     * @return 落盘后的**绝对路径**（可直接写系统剪贴板）；失败返回 null
     */
    suspend fun importImageFromSync(data: ByteArray, dataName: String?): String? {
        if (data.isEmpty()) return null
        if (data.size.toLong() > SYNC_IMAGE_HARD_MAX_BYTES) {
            Log.w(TAG, "Synced image exceeds hard cap (${data.size} bytes), skipped")
            return null
        }
        val extension = ClipboardImageStore.sniffExtension(data)
            ?: ClipboardImageStore.extensionForMime(mimeHintOf(dataName))
            ?: run {
                Log.w(TAG, "Unsupported synced image (dataName=$dataName), skipped")
                return null
            }
        val (width, height) = decodeBounds(data)
        val limits = ImageLimits(
            maxBytes = SYNC_IMAGE_HARD_MAX_BYTES,
            maxEdge = ClipboardImageStore.MAX_IMAGE_EDGE,
            maxCount = ClipboardImageStore.MAX_IMAGES,
            maxTotalBytes = maxOf(ClipboardImageStore.MAX_TOTAL_BYTES, SYNC_IMAGE_HARD_MAX_BYTES),
        )
        val relativePath = addImage(
            bytes = data,
            extension = extension,
            mimeHint = ClipboardImageStore.mimeForExtension(extension),
            width = width,
            height = height,
            limits = limits,
        ) ?: return null
        Log.d(TAG, "Imported synced image ($relativePath, ${data.size} bytes)")
        return imageStore.absoluteFile(relativePath).absolutePath
    }

    /** 从远端 `data_name`（`<hash>.<ext>`）推断 MIME，仅作类型兜底。 */
    private fun mimeHintOf(dataName: String?): String? {
        val extension = dataName?.substringAfterLast('.', "")?.lowercase()
        return if (extension.isNullOrEmpty()) null else ClipboardImageStore.mimeForExtension(extension)
    }

    /** 解析图片尺寸（只读头部，不解码像素，避免 OOM）；失败返回 (0, 0)。 */
    private fun decodeBounds(bytes: ByteArray): Pair<Int, Int> {
        return try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            options.outWidth.coerceAtLeast(0) to options.outHeight.coerceAtLeast(0)
        } catch (e: Exception) {
            0 to 0
        }
    }

    /**
     * 容量/数量配额收敛（须持有 [imageMutex] 调用）。
     *
     * **快路径**：先用两条 SQL 聚合（`COUNT(*)` / `SUM(sizeBytes)`）判断是否真的超配额，
     * 未超且本轮不需要孤儿清理就直接返回。
     *
     * 旧实现每次采集都无条件 `allImages()` 取全表行 + `allImagePaths()` 取全量路径 +
     * `cleanupOrphans()` 遍历整个 `files/clipboard_images/` 目录。图片条目接近上限
     * （[ClipboardImageStore.MAX_IMAGES] = 200）时，一次采集要读 200 行、扫 200+ 个文件，
     * 全部发生在 [imageMutex] 内，会顶住后续图片采集与图片同步导入。
     *
     * 淘汰候选仍由纯函数 [ClipboardImageStore.selectEvictions] 计算（置顶与保护集豁免），
     * 删除行后回收文件；孤儿清理改为「启动一次 + 每 [ORPHAN_SWEEP_INTERVAL] 次采集一次 +
     * 确实淘汰过条目时」——淘汰过就必须立刻扫，否则被删行的文件要等下一次周期性清理才回收。
     *
     * @param sweepOrphans 本轮是否顺带做整目录孤儿清理
     */
    private suspend fun enforceImageQuotaLocked(limits: ImageLimits, sweepOrphans: Boolean) {
        val count = dao.countImages()
        val totalBytes = dao.totalImageBytes()
        val overQuota = ClipboardImageStore.isOverQuota(
            count = count,
            totalBytes = totalBytes,
            maxImages = limits.maxCount,
            maxTotalBytes = limits.maxTotalBytes,
        )
        var evictedAny = false
        if (overQuota) {
            val images = dao.allImages().map { it.toClipboardItem() }
            val evicted = ClipboardImageStore.selectEvictions(
                images = images,
                protectedPaths = protectedImagePaths(),
                maxImages = limits.maxCount,
                maxTotalBytes = limits.maxTotalBytes,
            )
            if (evicted.isNotEmpty()) {
                dao.deleteImageByIds(evicted.map { it.id })
                evictedAny = true
                Log.d(
                    TAG,
                    "Image quota: evicted ${evicted.size} item(s) " +
                        "(count=$count/${limits.maxCount}, bytes=$totalBytes/${limits.maxTotalBytes})",
                )
            }
        }
        if (sweepOrphans || evictedAny) {
            val known = dao.allImagePaths().toSet()
            val removed = imageStore.cleanupOrphans(known)
            if (removed > 0) Log.d(TAG, "Image orphan sweep removed $removed file(s)")
        }
    }

    /**
     * 记一次图片入库并判断本轮是否该做孤儿清理（须持有 [imageMutex] 调用）。
     */
    private fun shouldSweepOrphansNow(): Boolean {
        capturesSinceOrphanSweep += 1
        if (capturesSinceOrphanSweep >= ORPHAN_SWEEP_INTERVAL) {
            capturesSinceOrphanSweep = 0
            return true
        }
        return false
    }

    /**
     * 当前生效的图片配额。**只有单张上限**可由设置页调整（设置 → 数据与同步 → 剪贴板），
     * 其余三项取 [ClipboardImageStore] 内置常量。
     */
    private class ImageLimits(
        val maxBytes: Long,
        val maxEdge: Int,
        val maxCount: Int,
        val maxTotalBytes: Long,
    )

    /** 总容量至少为单张上限（否则刚采集的图片会因容量超限被立刻淘汰，表现为"复制了却什么都没发生"）。 */
    private fun imageLimits(): ImageLimits {
        val maxBytes = SettingsPreferences.getClipboardImageMaxMb(context) * 1024L * 1024L
        return ImageLimits(
            maxBytes = maxBytes,
            maxEdge = ClipboardImageStore.MAX_IMAGE_EDGE,
            maxCount = ClipboardImageStore.MAX_IMAGES,
            maxTotalBytes = maxOf(ClipboardImageStore.MAX_TOTAL_BYTES, maxBytes),
        )
    }

    /** 当前受保护的图片路径（系统剪贴板仍指向本应用文件时不淘汰）。 */
    private fun protectedImagePaths(): Set<String> =
        selfClipboardImagePath?.let { setOf(it) } ?: emptySet()

    private fun clearSelfClipboardImage() {
        selfClipboardImagePath = null
        selfClipboardCachePath = null
    }

    private val database = ClipboardDatabase.getInstance(context)
    private val dao = database.clipboardDao()
    private val scope = ClipboardDatabase.scope()

    private val _clipboardItems = MutableStateFlow<List<ClipboardItem>>(emptyList())
    val clipboardItems: StateFlow<List<ClipboardItem>> = _clipboardItems.asStateFlow()

    private val _quickSendItems = MutableStateFlow<List<ClipboardItem>>(emptyList())
    val quickSendItems: StateFlow<List<ClipboardItem>> = _quickSendItems.asStateFlow()

    /** 本地剪贴板变更事件流（新增/更新条目时发射，供剪贴板同步等外部消费）。 */
    /**
     * 剪贴板变更事件（同步推送 / 插件 / 消费标记的入口）。
     *
     * `onBufferOverflow = DROP_OLDEST`：订阅者里有做网络 IO 的同步插件，默认 SUSPEND 语义下
     * 缓冲（16）一满，`emit` 就挂住调用方——旧实现里这发生在 `imageMutex` **锁内**，
     * 一个慢订阅者能把整个图片子系统（采集、同步导入、设置页清理）全部堵死。
     * 变更通知是幂等提示、丢最旧的没问题，绝不能让采集路径被订阅者拖住。
     */
    private val _clipboardChanged = MutableSharedFlow<ClipboardItem>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val clipboardChanged: SharedFlow<ClipboardItem> = _clipboardChanged.asSharedFlow()

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        migrateLegacyData()
        scope.launch {
            dao.observeAll().collectLatest { entries ->
                var visible = entries
                while (true) {
                    val now = System.currentTimeMillis()
                    val fresh = visible.filter {
                        it.type != ClipboardEntry.TYPE_OTP || OtpClipboardPolicy.isFresh(it.timestamp, now)
                    }
                    _clipboardItems.value = orderForPanel(fresh)
                    if (fresh.size != visible.size) {
                        try {
                            dao.deleteExpiredOtp(now - OtpCollector.FRESH_WINDOW_MS, now)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            FileLogger.e(TAG, "验证码临时条目清理失败", e)
                            delay(5_000)
                            continue
                        }
                        visible = fresh
                    }
                    val nextExpiry = fresh.asSequence()
                        .filter { it.type == ClipboardEntry.TYPE_OTP }
                        .minOfOrNull { it.timestamp + OtpCollector.FRESH_WINDOW_MS } ?: break
                    delay((nextExpiry - System.currentTimeMillis()).coerceAtLeast(0))
                }
            }
        }
        scope.launch {
            dao.observeQuickSend().collect { entries ->
                _quickSendItems.value = entries.map { it.toClipboardItem() }
            }
        }
        scope.launch {
            // 启动自检：多余图片文件（含上次被淘汰行残留、.tmp 半成品）与容量超限收敛
            runCatching {
                imageMutex.withLock {
                    capturesSinceOrphanSweep = 0
                    enforceImageQuotaLocked(imageLimits(), sweepOrphans = true)
                }
            }.onFailure { Log.w(TAG, "Clipboard image startup cleanup failed", it) }
            // 启动自检：emoji_cache（commitImage / 共享图片的中转副本）只写不清理，
            // 长期使用会无界增长；这里按「7 天 + 64MB」双阈值回收。
            runCatching { sweepEmojiCache() }
                .onFailure { Log.w(TAG, "Emoji cache sweep failed", it) }
            // 启动自检：上次没删干净的中转图
            runCatching { MediaBridge.sweepStale(context) }
                .onFailure { Log.w(TAG, "Media bridge startup sweep failed", it) }
        }
        // 存量重扫：3.4.14 之前入库的敏感内容没有 sensitive 标记，会照常进备份 zip 与云同步。
        //
        // 单独 launch 而不是跟在上面三条自检后面：那三条要扫图片目录/缓存（涉及磁盘遍历），
        // 串行执行会让重扫排到最后；而重扫是**隐私相关**的，越早完成越好。
        // 它自己只读数据库 + 跑正则，与目录扫描无依赖，可以并行。
        scope.launch {
            runCatching { rescanLegacySensitiveEntries() }
                .onFailure { Log.w(TAG, "剪贴板敏感存量重扫失败", it) }
        }
        startListening()
    }

    /**
     * 存量重扫：把历史遗留的「含高风险凭据但仍是普通文本」的条目改判为敏感类型。
     *
     * 为什么需要：3.4.14 才引入内容级敏感识别，此前入库的密码/卡号都是 `type=text`，
     * 会照常进备份 zip（明文）并推云同步。升级用户的历史数据必须补标一次。
     *
     * 幂等：已标记的条目不再是 `type='text'`，下次启动扫不到。
     * 只扫最近 [RESCAN_LIMIT] 条（按 timestamp 倒序）：全表上限是 1000，
     * 每条都要跑一遍正则，扫全部会在每次启动时白付 CPU；而需要补标的
     * 恰恰是最近复制的内容，旧条目本来就会被 trim 淘汰。
     */
    private suspend fun rescanLegacySensitiveEntries() {
        val texts = runCatching { dao.textEntriesForRescan(RESCAN_LIMIT) }.getOrNull() ?: return
        if (texts.isEmpty()) return
        var marked = 0
        for (entry in texts) {
            val text = entry.text
            if (text.isBlank()) continue
            if (ClipboardSensitivity.containsHighRiskCredential(text)) {
                // 按实际更新行数计数：并发场景下该行可能刚被删除或已标记，
                // UPDATE 影响 0 行不算补标成功（否则日志会虚报数量）。
                runCatching { dao.markSensitive(entry.id) }
                    .onSuccess { if (it > 0) marked++ }
            }
        }
        if (marked > 0) {
            FileLogger.i(TAG, "存量重扫：$marked 条历史条目补标为敏感（不再进备份/同步）")
        }
    }

    /**
     * 将旧版 SharedPreferences 中的剪贴板/快捷发送数据一次性迁移到 Room。
     * 幂等：prefs 无数据时直接返回；迁移成功后删除 prefs 键，避免重复迁移。
     */
    fun migrateLegacyData() {
        val legacyClipboard = prefs.getString(KEY_CLIPBOARD_ITEMS, null)
        val legacyQuickSend = prefs.getString(KEY_QUICK_SEND_ITEMS, null)
        if (legacyClipboard == null && legacyQuickSend == null) return
        scope.launch {
            try {
                val entries = mutableListOf<ClipboardEntry>()
                legacyClipboard?.let { str ->
                    deserializeItems(str).forEach { item ->
                        entries.add(item.toEntry())
                    }
                }
                legacyQuickSend?.let { str ->
                    deserializeItems(str).forEach { item ->
                        entries.add(item.toEntry())
                    }
                }
                if (entries.isNotEmpty()) {
                    dao.insertAll(entries)
                }
                prefs.edit()
                    .remove(KEY_CLIPBOARD_ITEMS)
                    .remove(KEY_QUICK_SEND_ITEMS)
                    .apply()
                Log.i(TAG, "Migrated ${entries.size} legacy clipboard items to Room")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to migrate legacy clipboard items", e)
            }
        }
    }

    /**
     * 面板展示顺序。
     *
     * 规则（用户 2026-11-17 明确要求）：
     *   1. **最新复制的那一条永远第一** —— 复制完立刻打开面板就要看到它，这是最高频场景；
     *   2. 其余条目里**置顶优先**，同组内按时间倒序；
     *   3. 一旦又复制了新内容，上一条「临时第一」自动回到第 2 步的位置
     *      （非置顶 ⇒ 落到置顶卡片之后），不需要任何额外状态。
     *
     * 入参来自 [ClipboardDao.observeAll]（已按 timestamp DESC），所以 [entries] 的第 0 项
     * 就是最新一条，无需再比较时间。
     */
    private fun orderForPanel(entries: List<ClipboardEntry>): List<ClipboardItem> {
        if (entries.size <= 1) return entries.map { it.toClipboardItem() }
        val newest = entries.first()
        val rest = entries.drop(1).sortedWith(
            compareByDescending<ClipboardEntry> { it.isPinned }.thenByDescending { it.timestamp }
        )
        return (listOf(newest) + rest).map { it.toClipboardItem() }
    }

    private fun deserializeItems(json: String): List<ClipboardItem> {
        if (json.isEmpty()) return emptyList()
        return json.split("|||").mapNotNull { itemStr ->
            val parts = itemStr.split(":::")
            if (parts.size == 5) {
                try {
                    ClipboardItem(
                        id = parts[0].toLong(),
                        text = parts[1].unescape(),
                        timestamp = parts[2].toLong(),
                        isPinned = parts[3].toBoolean(),
                        isQuickSend = parts[4].toBoolean()
                    )
                } catch (e: Exception) {
                    null
                }
            } else if (parts.size == 4) {
                try {
                    ClipboardItem(
                        id = parts[0].toLong(),
                        text = parts[1].unescape(),
                        timestamp = parts[2].toLong(),
                        isPinned = parts[3].toBoolean(),
                        isQuickSend = false
                    )
                } catch (e: Exception) {
                    null
                }
            } else null
        }
    }

    private fun String.unescape(): String {
        return this.replace("〈PIPE〉", "|||").replace("〈COLON〉", ":::")
    }

    private fun ClipboardItem.toEntry(): ClipboardEntry {
        return ClipboardEntry(
            id = 0,
            text = text,
            timestamp = timestamp,
            isPinned = isPinned,
            isQuickSend = isQuickSend,
            consumed = consumed,
            type = type,
            imagePath = imagePath,
            imageHash = imageHash,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            width = width,
            height = height
        )
    }

    private fun ClipboardEntry.toClipboardItem(): ClipboardItem {
        return ClipboardItem(
            id = id,
            text = text,
            code = code,
            timestamp = timestamp,
            isPinned = isPinned,
            isQuickSend = isQuickSend,
            consumed = consumed,
            type = type,
            imagePath = imagePath,
            imageHash = imageHash,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            width = width,
            height = height
        )
    }

    /**
     * 系统剪贴板监听是否已注册（回归防线：b592c882 曾漏调用 [startListening]，
     * 使复制图片/文本整体不入库。androidTest 断言此状态，防止再次误删）。
     */
    @Volatile
    internal var isListeningToSystemClipboard = false
        private set

    /**
     * 注册系统剪贴板变化监听。
     *
     * 幂等：系统侧重复注册同一 listener 会让每次剪贴板变化回调两次。
     * 除 init 外，[ensureListening] 也会调用它（服务重建后必须重新挂上）。
     */
    private fun startListening() {
        if (isListeningToSystemClipboard) return
        androidClipboardManager.addPrimaryClipChangedListener(clipboardListener)
        isListeningToSystemClipboard = true
    }

    /**
     * 确保监听已注册（可重复调用）。输入法服务每次重建都会调用：
     * 单例在本进程内只构造一次，而 [release] 在服务销毁时会把监听摘掉；
     * 若不在这里补回来，切一次输入法/被系统回收后**剪贴板采集永久失效**
     * （真机症状：复制任何内容都不进剪贴板面板，且没有任何日志）。
     */
    /**
     * 主动补采一次系统剪贴板。
     *
     * 为什么需要：Android 10+ 限制「非焦点应用读剪贴板」，监听器虽然会回调，
     * 但回调发生时输入法窗口往往还没显示（用户刚在别的 App 里点复制），
     * `primaryClip` 直接返回 null → 内容丢失。
     * 键盘弹出时输入法已获得焦点，是唯一可靠的读取时机，于是在 [onWindowShown]
     * 等可见性回调里补采一次，把"复制时没读到"的内容捡回来。
     *
     * 幂等：同一内容由 [addItem] 的 upsertAndTrim 按文本去重，重复采集不会产生新行。
     */
    fun captureCurrentClipboardNow() {
        currentCaptureSource = CaptureSource.PROBE
        try {
            readClipboard()
        } finally {
            currentCaptureSource = CaptureSource.LISTENER
        }
    }

    fun ensureListening() {
        startListening()
        FileLogger.i(TAG, "Clipboard listener ensured (listening=$isListeningToSystemClipboard)")
    }

    /** 注销系统剪贴板监听（服务销毁时调用；下次由 [ensureListening] 重新挂上）。 */
    fun release() {
        if (!isListeningToSystemClipboard) return
        runCatching { androidClipboardManager.removePrimaryClipChangedListener(clipboardListener) }
        isListeningToSystemClipboard = false
    }

    /**
     * 补采命中文本时的入库判定。
     *
     * 键盘每次弹出都会补采一次（Android 10+ 后台读不到剪贴板，只有键盘可见时可靠），
     * 所以这里必须区分「用户刚复制的新内容」与「一直没变过的旧剪贴板」——后者若也入库，
     * 等于每弹一次键盘就把同一条旧内容 revive 一遍：timestamp 被刷新 → 永远落在 30 秒
     * 窗口内 → 候选栏反复出现。日志表现就是同一条 len=5 在 20 分钟内「入库」7 次。
     *
     * 判据用三条事实，而不是模糊的时间窗口：
     * - [clipboardChangedSinceRecord]：本进程内监听器是否报告过变更（后台读不到内容时，
     *   回调本身仍能证明剪贴板变了）；
     * - 面板里是否已有同文本条目（`known`）；
     * - 该条目是否已被消费（`consumed`）。
     *
     * 四种组合：
     * | known | 变过 | 动作 |
     * |-------|------|------|
     * | null  | 任意 | 入库 —— 面板里从没见过这段内容（含「复制时本进程还没起来」的场景，
     * |       |      |   此时监听器不会回调、标志为 false，但内容确实是新的） |
     * | 有    | 否   | 跳过 —— 旧剪贴板，重复入库只会无谓刷新时间戳 |
     * | 有    | 是   | 未消费 → 跳过（已在候选栏）；已消费 → 入库复活（用户又复制了同一段） |
     */
    private fun recordProbeText(text: String) {
        if (text.isBlank()) return
        if (text.length > MAX_TEXT_CHARS) {
            // 超长文本在补采路径同样丢弃，但要留痕：这里以前用 android.util.Log，
            // 默认日志级别下不落盘，用户只看到「复制了没进面板」而无从排查。
            FileLogger.w(TAG, "补采命中超长文本 len=${text.length}，未入库")
            return
        }
        val known = _clipboardItems.value.firstOrNull { it.text == text && !it.isOtp }
        // 「还在候选栏窗口内」与「未被消费」是两件事：复制后隔一段时间才弹出键盘时，
        // 条目可能未消费但已超出展示窗口，此时必须重新入库让它回到候选栏。
        // 判据必须与 [getRecentItems] 的展示窗口一致（CANDIDATE_WINDOW_MS），
        // 否则会出现「判定说在窗口里、候选栏实际已把它过滤掉」的自相矛盾。
        val stillVisible = known != null &&
            System.currentTimeMillis() - known.timestamp < CANDIDATE_WINDOW_MS
        val decision = ClipboardProbePolicy.decide(
            seenInPanel = known != null,
            consumed = known?.consumed == true,
            changedSinceRecord = clipboardChangedSinceRecord,
            stillVisible = stillVisible,
        )
        if (decision == ClipboardProbePolicy.Action.SKIP) {
            FileLogger.d(TAG, "补采跳过 id=${known?.id}（未变更的旧剪贴板或已在候选栏）")
            return
        }
        clipboardChangedSinceRecord = false
        if (known != null) {
            FileLogger.d(TAG, "补采命中已消费条目 id=${known.id}，按重新复制复活")
        }
        addItem(text)
    }

    /**
     * 防抖：同一条文本在极短时间内被重复提交时只入库一次。
     *
     * 为什么会重复：监听回调与「键盘弹出补采」是两条独立路径，同一次复制可能两边
     * 都判定为「需要入库」，真机日志里表现为同一条文本在 8 毫秒内「入库」两次。
     * 库里有文本唯一约束不会产生重复行，但会多一次 revive（刷新 timestamp）
     * 与一次多余的 `clipboardChanged` 发射，表现为候选栏被无谓打断。
     */
    @Volatile
    private var lastAddText: String? = null
    @Volatile
    private var lastAddAt = 0L
    private val ADD_DEBOUNCE_MS = 500L

    /**
     * 剪贴板条目在候选栏的**展示窗口**（毫秒）。
     *
     * 用户要求是「复制后每次进入输入框都展示，直到被消费」。但纯按 consumed 判定会让
     * 很久以前的条目无限期挂着（实测会把前一天的复制内容也推上候选栏）。
     * 折中为 30 分钟：覆盖「复制 → 切应用 → 回来粘贴」的真实节奏，
     * 又不会让陈旧内容常驻。旧实现是 30 秒 —— 太短，复制完切个应用回来就没了，
     * 这是「复制了内容有时候不在候选栏显示」的主因之一。
     */
    internal val CANDIDATE_WINDOW_MS = 30 * 60 * 1000L

    /** 通知验证码仅作短期本地条目，不发出同步/插件变更事件。 */
    fun addOtp(text: String, capturedAt: Long) {
        if (text.length !in 4..8 || text.any { it !in '0'..'9' }) return
        if (!OtpClipboardPolicy.isFresh(capturedAt, System.currentTimeMillis())) return
        scope.launch {
            try {
                textWriteMutex.withLock {
                    if (OtpClipboardPolicy.isFresh(capturedAt, System.currentTimeMillis())) {
                        dao.upsertOtp(text, capturedAt)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FileLogger.e(TAG, "验证码临时保存失败", e)
            }
        }
    }

    fun addItem(text: String) {
        if (text.isBlank()) return
        // 超大文本（几 MB 的 JSON/日志）会把整串写进 Room + StateFlow + 候选栏，
        // 直接卡 UI 帧；超过上限不入库。
        if (text.length > MAX_TEXT_CHARS) {
            FileLogger.w(TAG, "剪贴板文本超长 len=${text.length}（上限 $MAX_TEXT_CHARS），未入库")
            return
        }
        val now = System.currentTimeMillis()
        if (text == lastAddText && now - lastAddAt < ADD_DEBOUNCE_MS) {
            FileLogger.d(TAG, "剪贴板入库去抖：同文本 500ms 内重复提交，跳过")
            return
        }
        lastAddText = text
        lastAddAt = now
        scope.launch {
            var rowId = 0L
            // 类型要在发射事件时一起带出去：同步桥按 item.type 决定是否外传
            // （OtpClipboardPolicy.canSync 排除 TYPE_SENSITIVE）。只存库不带出去的话，
            // 事件里 type 会退回默认 TYPE_TEXT → 敏感凭据被推上云端。
            var entryType = ClipboardEntry.TYPE_TEXT
            runCatching {
                // 串行化「按文本去重 + 插入」：监听回调与键盘补采是两条独立链路，
                // upsertAndTrim 内部是「先 findByText 再 insert」，并发时两边都可能读到
                // null，插出两行同文本（面板出现重复卡片，markConsumed(text) 还会标错行）。
                // 库里的 text 索引不是唯一索引，靠 SQL 挡不住。
                // 内容级敏感识别：密码/证件号/银行卡/密钥这类用户复制的明文，
                // 仍要入库（用户复制完要能粘回去），但标记为 TYPE_SENSITIVE 以排除
                // 备份与云同步——那两处是真正的外泄面（zip 明文 + 上传第三方云）。
                entryType = if (ClipboardSensitivity.containsHighRiskCredential(text)) {
                    ClipboardEntry.TYPE_SENSITIVE
                } else {
                    ClipboardEntry.TYPE_TEXT
                }
                if (entryType == ClipboardEntry.TYPE_SENSITIVE) {
                    FileLogger.i(TAG, "剪贴板入库：含高风险凭据，标记为敏感条目（不进备份/同步）")
                }
                rowId = textWriteMutex.withLock {
                    dao.upsertAndTrim(text, System.currentTimeMillis(), MAX_ITEMS, entryType)
                }
            }.onFailure {
                // 入库失败必须留痕：用户只会看到"复制了没进面板"，无从判断是采集没触发
                // 还是写库失败。写进 xime 日志文件才可排查。
                FileLogger.e(TAG, "剪贴板入库失败: len=${text.length}", it)
                return@launch
            }
            FileLogger.i(TAG, "剪贴板入库: len=${text.length} id=$rowId")
            // 发射真实 id：消费方（同步推送/插件/消费标记）依赖它做去重与回写，
            // 旧实现这里恒为 0，按 id 的逻辑会静默失效。
            _clipboardChanged.emit(
                ClipboardItem(
                    id = rowId,
                    text = text,
                    timestamp = System.currentTimeMillis(),
                    type = entryType
                )
            )
        }
    }

    fun removeItem(id: Long) {
        scope.launch {
            deleteEntriesAndFiles(listOf(id))
        }
    }

    /** 批量删除剪贴板条目（仅 isQuickSend = 0，不影响快捷发送）。 */
    fun removeItems(ids: List<Long>) {
        if (ids.isEmpty()) return
        scope.launch {
            deleteEntriesAndFiles(ids)
        }
    }

    /** 清空剪贴板（异步；仅 isQuickSend = 0，不影响快捷发送）。见 [clearClipboardAndWait]。 */
    fun clearClipboard() {
        scope.launch { clearClipboardAndWait() }
    }

    /**
     * 清空剪贴板并等待完成（存储空间页清理后需立即重新统计，不能等异步任务）。
     * 文本条目随数据库删除；图片条目额外回收磁盘文件，最后兜底清理
     * 数据库已无引用的残留（半截 .tmp、异常退出遗留），保证统计页清理后占用归零。
     */
    suspend fun clearClipboardAndWait() {
        // 与图片落盘串行，避免清理过程中又有新图写入（清完即变孤儿）
        imageMutex.withLock {
            val paths = dao.allImages().map { it.imagePath }
            dao.clearAllClipboard()
            paths.forEach { imageStore.delete(it) }
            val removed = imageStore.cleanupOrphans(emptySet())
            if (removed > 0) Log.d(TAG, "Clipboard clear: removed $removed orphan image file(s)")
            // 历史已清空，系统剪贴板若仍指向本应用文件也不再需要保护
            clearSelfClipboardImage()
        }
    }

    /** 删除条目并回收对应图片文件（文本条目无文件，行为不变）。 */
    private suspend fun deleteEntriesAndFiles(ids: List<Long>) {
        // 必须与 addImage / 配额收敛共用一把锁：否则「用户删条目」与「同一张图又被复制」
        // 交错时，addImage 命中同一 hash 只做 revive，删除方随后把行与文件一起删掉 →
        // 库里没有任何行引用该文件，系统剪贴板却仍指向它，粘贴失败且孤儿清理救不回来
        // （孤儿清理只会删没人引用的文件，不会把「有行无文件」修回去）。
        imageMutex.withLock {
            val paths = dao.findByIds(ids).filter { it.imagePath.isNotEmpty() }.map { it.imagePath }
            dao.deleteClipboardByIds(ids)
            paths.forEach { imageStore.delete(it) }
        }
    }

    fun splitItem(id: Long) {
        scope.launch {
            val item = _clipboardItems.value.find { it.id == id } ?: return@launch
            if (item.isOtp) return@launch
            dao.deleteClipboardById(id)
            val now = System.currentTimeMillis()
            item.text.forEachIndexed { index, char ->
                dao.insert(
                    ClipboardEntry(
                        text = char.toString(),
                        timestamp = now + index
                    )
                )
            }
        }
    }

    fun clearAll() {
        scope.launch {
            // 与图片落盘串行，避免并发采集时清掉刚写入的文件（与 clearClipboardAndWait 一致）；
            // 清完同步清除保护标记——被删的非置顶图已不存在，系统剪贴板保护不再有意义
            imageMutex.withLock {
                // 仅清非置顶；图片条目同步回收文件（与 clearClipboard 一致）
                val paths = dao.allImages().filter { !it.isPinned }.map { it.imagePath }
                dao.clearUnpinned()
                paths.forEach { imageStore.delete(it) }
                clearSelfClipboardImage()
            }
        }
    }

    fun addToQuickSend(id: Long) {
        scope.launch {
            dao.addQuickSend(id, System.currentTimeMillis(), MAX_QUICK_SEND_ITEMS)
        }
    }

    fun removeFromQuickSend(id: Long) {
        scope.launch {
            dao.deleteQuickSendById(id)
        }
    }

    fun togglePinQuickSend(id: Long) {
        scope.launch {
            dao.updateTimestamp(id, System.currentTimeMillis())
        }
    }

    /**
     * 剪贴板条目置顶开关。
     *
     * 置顶的语义与「快捷发送置顶」不同：这里是真的固定——置顶条目永不被
     * 数量上限/图片配额淘汰（DAO 的 trimUnpinned / trimImages 都带 isPinned = 0），
     * 且在列表中排在未置顶项之前（observeAll 的 ORDER BY isPinned DESC）。
     */
    fun togglePinClipboardItem(id: Long) {
        scope.launch {
            val current = dao.findById(id) ?: return@launch
            dao.setPinned(id, !current.isPinned)
        }
    }

    fun updateQuickSendItem(id: Long, newText: String, newCode: String = ""): Boolean {
        if (newText.isBlank()) return false
        // 快捷发送会随完整备份外传（backupEntries 收 isQuickSend 行），
        // 手动编辑进去的密码/卡号同样要拦。与 addQuickSend 的提升路径同口径。
        if (ClipboardSensitivity.containsHighRiskCredential(newText)) {
            FileLogger.w(TAG, "拒绝把含高风险凭据的文本设为快捷发送")
            return false
        }
        val index = _quickSendItems.value.indexOfFirst { it.id == id }
        if (index < 0) return false
        scope.launch {
            dao.updateQuickSendItem(id, newText, newCode.trim(), System.currentTimeMillis())
        }
        return true
    }

    /**
     * 新建快捷发送条目。
     *
     * @return false = 被拒绝（空白文本或含高风险凭据）。调用方**必须**据此提示用户，
     *   否则用户看到输入框清空了、列表里却没出现，会以为 App 坏了。
     */
    fun addQuickSendItem(text: String, code: String = ""): Boolean {
        if (text.isBlank()) return false
        // 快捷发送条目会进备份包，敏感内容不得写入
        if (ClipboardSensitivity.containsHighRiskCredential(text)) {
            FileLogger.w(TAG, "拒绝把含高风险凭据的文本设为快捷发送")
            return false
        }
        scope.launch {
            dao.insertQuickSend(text, code.trim(), System.currentTimeMillis(), MAX_QUICK_SEND_ITEMS)
        }
        return true
    }

    /**
     * 把文本写回系统剪贴板。
     *
     * 两个防护（此前都没有，可由远端同步内容直接触发进程崩溃）：
     * 1. **长度闸**：与采集侧同一把尺子 [MAX_TEXT_CHARS]。同步拉取的远端文本不受
     *    本地采集上限约束，几 MB 的 blob 会直接抛 TransactionTooLargeException。
     * 2. **异常兜底**：setPrimaryClip 会抛 TransactionTooLargeException /
     *    SecurityException / IllegalStateException（部分 ROM 在无焦点时拦截）。
     *    调用方 ClipboardSyncBridge 的协程没有异常处理器，裸抛 = 输入法进程崩溃。
     *    失败时必须回滚 selfWrittenText，否则这个残留标记会把下一次**真实**的同文本
     *    复制误判为自写而丢弃。
     *
     * @return true 表示已成功写入系统剪贴板
     */
    fun copyToSystemClipboard(text: String): Boolean {
        if (text.length > MAX_TEXT_CHARS) {
            FileLogger.w(TAG, "拒绝写回超长文本 len=${text.length}（上限 $MAX_TEXT_CHARS）")
            return false
        }
        // 空操作写直接跳过：剪贴板里已经是一模一样的文本时，setPrimaryClip 会白白触发一次
        // OnPrimaryClipChangedListener，而这次回调正是「点选剪贴板上屏后，候选栏又把它显示
        // 出来」的源头（采集 → 该行 consumed 被 revive 复位 → 又进候选栏）。剪贴板候选上屏
        // 时内容本来就在剪贴板里，绝大多数情况都是空操作。
        if (ClipboardPrivacy.isNoOpWrite(text) { androidClipboardManager.primaryClip }) {
            FileLogger.d(TAG, "copyToSystemClipboard skipped: clipboard already holds same text (len=${text.length})")
            return true
        }
        // 先打标记再写：监听回调是异步的，必须先置位才能拦住自我采集
        selfWrittenText = text
        selfWrittenUntilMs = SystemClock.uptimeMillis() + ClipboardSelfWritePolicy.SUPPRESS_WINDOW_MS
        return try {
            androidClipboardManager.setPrimaryClip(ClipData.newPlainText("kime_clipboard", text))
            true
        } catch (e: Exception) {
            selfWrittenText = null
            selfWrittenUntilMs = 0L
            FileLogger.w(TAG, "setPrimaryClip 失败 len=${text.length}: ${e.message}", e)
            false
        }
    }

    /**
     * 当前系统剪贴板文本。
     *
     * @param allowSensitive 是否允许返回「内容含高风险凭据」的文本。
     *   默认 true（用户主动粘贴场景需要它）；**交给第三方/上传的路径必须传 false**——
     *   AI 工具面板会把这里的内容当 `inputText` 发给插件，而 ai-reply / qwen-translate
     *   等插件声明了 allowCustomHosts，等于直发第三方 LLM。
     */
    fun getCurrentClipboardText(allowSensitive: Boolean = true): String? {
        val text = ClipboardPrivacy.readText { androidClipboardManager.primaryClip } ?: return null
        if (!allowSensitive && ClipboardSensitivity.containsHighRiskCredential(text)) {
            FileLogger.w(TAG, "剪贴板内容含高风险凭据，已拒绝交给外发路径")
            return null
        }
        return text
    }

    /**
     * 候选栏展示的剪贴板项：**最近若干条未消费的条目**。
     *
     * 展示判据是 `consumed`（用户点选上屏后不再显示）+ 一个**宽松的**时间窗口
     * [CANDIDATE_WINDOW_MS]（30 分钟）+ 条数上限 [maxItems]。
     *
     * 旧实现的时间窗口是 30 秒，等于「复制后超过 30 秒没弹键盘就不再提示」。
     * 真实场景极易触发：复制 → 切到别的应用 → 过一会儿才点输入框，内容就"消失"了。
     * 用户反馈的「复制了内容有时候不在候选栏显示」主要就是这条。
     * 放宽到 30 分钟后，又用 [maxItems] 和窗口一起挡住「昨天的内容常驻候选栏」。
     *
     * 文本与**图片一并返回**（决策 D9：图片候选与文本候选同栏混排，图片条目 `text` 为空串）：
     * 返回顺序即候选栏索引顺序，调用方按 index 取用，**此处不可再过滤**，否则索引错位。
     * 图片点选走 [selectClipboardImage][com.kingzcheung.xime.service.ImeTextCommit.selectClipboardImage]。
     */
    fun getRecentItems(
        maxItems: Int = 5,
        withinMs: Long = CANDIDATE_WINDOW_MS,
    ): List<ClipboardItem> {
        val now = System.currentTimeMillis()
        // 两个约束缺一不可：
        // - consumed：用户点选上屏后不再显示（这是主要语义）；
        // - withinMs：复制后很久都没用的条目不该无限期挂在候选栏上。
        //   窗口从 30 秒放宽到 30 分钟 —— 30 秒太短，复制完切个应用回来就没了，
        //   这正是「复制了内容有时候不显示」的主因；30 分钟足够覆盖「复制→切应用→
        //   回来粘贴」的真实节奏，又不会让昨天的内容一直挂着。
        return _clipboardItems.value.asSequence()
            .filter {
                !it.consumed && now - it.timestamp < withinMs &&
                    (!it.isOtp || OtpClipboardPolicy.isFresh(it.timestamp, now))
            }
            .take(maxItems)
            .toList()
    }

    /**
     * 标记指定文本的剪贴板条目为"已消费"（候选栏不再显示）。
     *
     * 按 id 更新，而不是按文本再查一遍：调用方（[com.kingzcheung.xime.service.ImeTextCommit]）
     * 手里本来就有被点选条目的 id。旧实现按文本 `maxByOrNull { timestamp }` 兜底匹配，
     * 上屏时会把该内容写回系统剪贴板，如果此刻恰好又插入了同文本的新行（revive/补采竞态），
     * 就会标到**另一行**上——被点的那行仍是 consumed=0，下次进输入框继续显示。
     *
     * 保留文本入参：调用点较多，且需要兼容「没拿到 id」的旧调用路径。
     */
    fun markConsumed(text: String) {
        scope.launch {
            val item = _clipboardItems.value
                .filter { it.text == text && !it.consumed && !it.isOtp }
                .maxByOrNull { it.timestamp } ?: return@launch
            dao.markConsumed(item.id)
        }
    }

    /**
     * 按 id 精确标记已消费（剪贴板候选点选上屏的主路径）。
     *
     * 与 [markConsumed] 的区别：不重新按文本查找，直接用点选时的 id，
     * 避免「文本相同的新行」把标记吃掉。
     */
    fun markConsumedExact(id: Long) {
        scope.launch {
            dao.markConsumed(id)
        }
    }

    /** 按 id 标记已消费（图片条目经面板点选后调用）。 */
    fun markConsumedById(id: Long) {
        scope.launch {
            dao.markConsumed(id)
        }
    }

    /** 图片条目的绝对文件（不存在返回 null）——点选回写/直插用。 */
    fun imageFileOf(item: ClipboardItem): File? {
        if (!item.isImage || item.imagePath.isEmpty()) return null
        val file = imageStore.absoluteFile(item.imagePath)
        return if (file.exists()) file else null
    }

    /**
     * 图片占用快照（剪贴板设置页展示"已用空间"）。
     * @param count 图片条目数
     * @param bytes 条目登记的原始字节合计（用于与容量上限对比）
     * @param fileBytes 图片目录实际占用（含残留，用于展示清理效果）
     */
    suspend fun imageUsage(): ImageUsage = imageMutex.withLock {
        ImageUsage(
            count = dao.countImages(),
            bytes = dao.totalImageBytes(),
            fileBytes = imageStore.usedBytes(),
        )
    }

    /**
     * 把图片写入系统剪贴板。
     *
     * @param imagePath 图片文件绝对路径
     * @param label ClipData 标签（默认沿用 Emoji 路径的 emoji_image）
     * @param shareCacheCopy true（Emoji 原行为）：先复制到 `cacheDir/emoji_cache` 再共享，
     *   避免把插件资源/临时文件直接暴露；false（剪贴板图片）：直接共享 `files/clipboard_images`
     *   原文件，配合淘汰保护集保证粘贴方读取期间文件不被回收。
     * @param useMediaStoreUri true 时优先用 MediaStore 中转 URI（[MediaBridge]）而非
     *   FileProvider URI：MediaStore 的 `content://media/...` 是系统公共媒体库，
     *   部分应用读第三方 `fileprovider` URI 拿不到权限；此参数作为这类场景的兼容路径。
     */
    fun copyImageToSystemClipboard(
        imagePath: String,
        label: String = "emoji_image",
        shareCacheCopy: Boolean = true,
        useMediaStoreUri: Boolean = false,
    ): Boolean {
        return try {
            val imageFile = File(imagePath)
            if (!imageFile.exists()) {
                Log.e(TAG, "Image file not found: $imagePath")
                return false
            }

            val sharedFile = if (shareCacheCopy) {
                val cacheDir = File(context.cacheDir, "emoji_cache")
                if (!cacheDir.exists()) {
                    cacheDir.mkdirs()
                }
                // 内容寻址：同名不同内容的图片（各 emoji 包里的 1.png 很常见）曾互相覆盖，
                // 系统剪贴板 URI 仍指向该路径 → 粘贴出另一张图。
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(imageFile.readBytes())
                    .joinToString("") { "%02x".format(it) }
                val extension = imageFile.extension.lowercase()
                val fileName = if (extension.isEmpty()) digest else "$digest.$extension"
                val cacheFile = File(cacheDir, fileName)
                if (!cacheFile.exists() || cacheFile.length() != imageFile.length()) {
                    FileInputStream(imageFile).use { input ->
                        cacheFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                }
                cacheFile
            } else {
                imageFile
            }

            val uri = if (useMediaStoreUri) {
                // MediaStore 公共 URI（接收方按媒体权限即可读，兼容性更好）
                val mime = ClipboardImageStore.mimeForExtension(imageFile.extension) ?: "image/jpeg"
                MediaBridge.insert(context, sharedFile, mime)
                    ?: getContentUriForImage(sharedFile, imageFile)
            } else {
                getContentUriForImage(sharedFile, imageFile)
            } ?: return false

            val clip = ClipData.newUri(context.contentResolver, label, uri)
            androidClipboardManager.setPrimaryClip(clip)

            // 只有共享原文件（files/clipboard_images）时才需要淘汰保护；
            // MediaStore 中转文件由 MediaBridge 的 TTL 自动清理，不进 files 淘汰保护集。
            // cache 副本不受图片配额约束，但启动清理会删它 —— 记下路径让 sweep 跳过。
            selfClipboardImagePath = if (shareCacheCopy || useMediaStoreUri) {
                null
            } else {
                ClipboardImageStore.relativePathOf(context.filesDir, sharedFile)
            }
            selfClipboardCachePath = if (shareCacheCopy) sharedFile.absolutePath else null

            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to copy image to clipboard", e)
            false
        }
    }

    /**
     * 拖拽发送用：图片的可共享 content URI。
     * FileProvider 优先（零写入，接收方靠拖拽的 URI 读授权）；仅 FileProvider 抛错时走
     * [MediaBridge] 中转（Download/Xime，不写相册，用完即删）。取不到返回 null（回退长按菜单）。
     */
    fun dragImageUri(item: ClipboardItem): Uri? {
        val file = imageFileOf(item) ?: return null
        try {
            return fileProviderUri(file)
        } catch (e: Exception) {
            Log.w(TAG, "FileProvider getUriForFile failed for drag, falling back to MediaStore bridge", e)
        }
        val mime = ClipboardImageStore.mimeForExtension(file.extension) ?: "image/jpeg"
        return MediaBridge.insert(context, file, mime)
    }

    /**
     * 生成图片 content URI（复制到系统剪贴板 / Emoji 共享）：FileProvider 优先，
     * 抛错时降级 [MediaBridge] 中转（不写相册）。
     *
     * @param sharedFile 共享给外部的文件（FileProvider 用）
     * @param sourceFile 原始图片文件（中转与 MIME 推断用）
     */
    private fun getContentUriForImage(sharedFile: File, sourceFile: File = sharedFile): Uri? {
        try {
            return fileProviderUri(sharedFile)
        } catch (e: Exception) {
            Log.w(TAG, "FileProvider getUriForFile failed, falling back to MediaStore bridge", e)
        }
        val mime = ClipboardImageStore.mimeForExtension(sourceFile.extension) ?: "image/jpeg"
        return MediaBridge.insert(context, sourceFile, mime)
    }

    /** FileProvider URI（`files-path` 已覆盖 `files/clipboard_images` 与 `cache/emoji_cache`）。 */
    private fun fileProviderUri(file: File): Uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )
}

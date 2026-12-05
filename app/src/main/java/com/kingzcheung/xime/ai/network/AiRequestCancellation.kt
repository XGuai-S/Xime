package com.kingzcheung.xime.ai.network

import okhttp3.Call
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Tracks the blocking OkHttp calls owned by one voice pipeline invocation. */
class AiRequestCancellation {
    private val cancelled = AtomicBoolean(false)
    private val activeCalls = ConcurrentHashMap.newKeySet<Call>()

    fun cancel() {
        if (!cancelled.compareAndSet(false, true)) return
        activeCalls.toList().forEach { call -> runCatching { call.cancel() } }
    }

    /** 本次请求是否已被主动取消（供调用方判定"取消"而非"失败"）。 */
    val isCancelled: Boolean get() = cancelled.get()

    internal fun execute(call: Call): Response {
        if (cancelled.get()) {
            call.cancel()
            throw RequestCancelledException()
        }
        activeCalls.add(call)
        try {
            if (cancelled.get()) call.cancel()
            return call.execute()
        } finally {
            activeCalls.remove(call)
        }
    }
}

/**
 * 语音网络请求被主动取消。
 *
 * 单独类型（而非裸 `IOException`）让上层能可靠区分「用户取消」与「网络失败」：
 * 旧实现抛普通 IOException，取消后仍会走降级上屏/错误提示。
 */
class RequestCancelledException : IOException("语音网络请求已取消")

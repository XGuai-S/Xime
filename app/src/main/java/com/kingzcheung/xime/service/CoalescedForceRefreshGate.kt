package com.kingzcheung.xime.service

/**
 * 合并并发词库刷新请求；普通刷新运行时到达的强制刷新会在当前轮结束后再跑一轮。
 */
internal class CoalescedForceRefreshGate {
    private var running = false
    private var forcePending = false

    @Synchronized
    fun tryStart(force: Boolean): Boolean {
        if (running) {
            if (force) forcePending = true
            return false
        }
        running = true
        forcePending = false
        return true
    }

    /** 返回 true 表示必须立即再执行一轮强制刷新。 */
    @Synchronized
    fun finishPass(): Boolean {
        if (forcePending) {
            forcePending = false
            return true
        }
        running = false
        return false
    }

    @Synchronized
    fun abort() {
        running = false
        forcePending = false
    }
}

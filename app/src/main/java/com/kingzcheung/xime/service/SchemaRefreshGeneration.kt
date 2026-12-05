package com.kingzcheung.xime.service

/**
 * 只允许最近一次方案元数据刷新发布 UI；直接切换/发布会使排队中的旧读取作废。
 */
internal class SchemaRefreshGeneration {
    private val lock = Any()
    private var generation = 0L

    fun begin(): Long = synchronized(lock) { ++generation }

    fun invalidate() {
        synchronized(lock) { generation++ }
    }

    fun publishIfCurrent(request: Long, publish: () -> Unit): Boolean = synchronized(lock) {
        if (generation != request) return@synchronized false
        publish()
        true
    }
}

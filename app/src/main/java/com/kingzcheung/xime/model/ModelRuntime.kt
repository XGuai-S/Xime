package com.kingzcheung.xime.model

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * 模型运行时生命周期管理器。
 *
 * 统一管理 AI 模型的内存加载、释放、引用计数和内存压力回调。
 * 三个等级：
 * - **HOT**（[keepWarm]）：常驻内存，`onTrimMemory` 不会释放
 * - **WARM**（默认）：引用计数归零后自动释放
 * - **COLD** / **OFF**：未加载
 *
 * 业务层通过 [load]/[unload] 管理引用计数，通过 [keepWarm]/[releaseWarm] 控制常驻标记。
 * 引擎自身在 [markLoaded]/[markUnloaded] 同步状态。
 */
object ModelRuntime {

    private const val TAG = "ModelRuntime"

    private data class Registration(
        val loader: suspend () -> Boolean,
        val releaser: () -> Unit,
        val label: String
    )

    private class State {
        val lock = Any()
        var refCount = 0
        var loaded = false
        var hot = false
        var revision = 0L
        var loadingRevision: Long? = null
        var pendingRelease: CompletableDeferred<Unit>? = null
        val mutex = Mutex()
    }

    private val registry = ConcurrentHashMap<String, Registration>()
    private val states = ConcurrentHashMap<String, State>()
    private var attached = false

    /** 注册 [ComponentCallbacks2] 监听系统内存压力。在 [Application.onCreate] 中调用一次。 */
    fun attach(context: Context) {
        if (attached) return
        attached = true
        (context.applicationContext as Application).registerComponentCallbacks(trimCallbacks)
        FileLogger.i(TAG, "ModelRuntime attached")
    }

    /**
     * 注册模型的加载/释放函数。
     * [loader] 在首次 [load] 时调用，[releaser] 在引用归零且非 HOT 时触发。
     * 重复注册同一 [id] 会被跳过。
     */
    fun register(
        id: String,
        loader: suspend () -> Boolean,
        releaser: () -> Unit,
        label: String = id
    ) {
        if (registry.containsKey(id)) {
            FileLogger.w(TAG, "Model '$id' already registered, skipping")
            return
        }
        registry[id] = Registration(loader, releaser, label)
        FileLogger.i(TAG, "Registered model: $label ($id)")
    }

    /**
     * 由引擎在初始化成功后调用，标记模型为已加载。
     * 用于引擎自注册场景（引擎在 [initialize] 内主动同步状态到 ModelRuntime）。
     */
    fun markLoaded(id: String): Boolean {
        val state = states.getOrPut(id) { State() }
        return synchronized(state.lock) {
            if (state.pendingRelease != null ||
                state.loadingRevision?.let { it != state.revision } == true
            ) return@synchronized false
            if (!state.loaded) {
                state.loaded = true
                state.refCount = 1
            }
            true
        }
    }

    /** 由引擎在释放后调用，标记模型为未加载。 */
    fun markUnloaded(id: String) {
        val state = states.getOrPut(id) { State() }
        synchronized(state.lock) {
            state.revision++
            state.loaded = false
            state.refCount = 0
        }
    }

    /**
     * 加载模型（引用计数 +1）。
     * 首次加载时调用 [register] 注册的 [loader]，后续调用仅递增引用计数。
     * @return 加载是否成功
     */
    suspend fun load(id: String): Boolean {
        val reg = registry[id] ?: run {
            FileLogger.w(TAG, "load: unknown model '$id'")
            return false
        }
        val state = states.getOrPut(id) { State() }
        return state.mutex.withLock {
            var revision: Long
            while (true) {
                val pending = synchronized(state.lock) {
                    val releasing = state.pendingRelease
                    if (releasing == null) {
                        if (state.loaded) {
                            state.refCount++
                            return true
                        }
                        state.loadingRevision = state.revision
                    }
                    releasing
                }
                if (pending == null) {
                    revision = synchronized(state.lock) { state.loadingRevision!! }
                    break
                }
                pending.await()
            }
            FileLogger.i(TAG, "${reg.label}: loading...")
            val loaded = try {
                reg.loader()
            } catch (e: CancellationException) {
                val acquired = synchronized(state.lock) {
                    state.loadingRevision = null
                    state.revision == revision && state.loaded
                }
                if (acquired) unload(id)
                throw e
            } catch (e: Exception) {
                FileLogger.e(TAG, "${reg.label}: load failed", e)
                false
            }
            synchronized(state.lock) {
                state.loadingRevision = null
                if (state.revision != revision || state.pendingRelease != null) {
                    return@synchronized false
                }
                // 引擎可能已 markLoaded，期间 tryLoad 取得的引用不能被重置。
                if (loaded && !state.loaded) {
                    state.loaded = true
                    state.refCount = 1
                } else if (!loaded) {
                    state.loaded = false
                    state.refCount = 0
                }
                loaded
            }
        }
    }

    /**
     * 尝试引用已加载的模型（引用计数 +1）。
     * 如果模型尚未加载则返回 false，不触发加载。
     */
    fun tryLoad(id: String): Boolean {
        val state = states[id] ?: return false
        return synchronized(state.lock) {
            if (!state.loaded || state.pendingRelease != null) return@synchronized false
            state.refCount++
            true
        }
    }

    /**
     * 卸载模型（引用计数 -1）。
     * 引用计数归零且非 HOT 时调用 [register] 注册的 [releaser]，释放引擎资源。
     */
    fun unload(id: String) {
        val state = states[id] ?: return
        val reg = registry[id] ?: return
        val pending = synchronized(state.lock) {
            state.refCount = (state.refCount - 1).coerceAtLeast(0)
            if (state.refCount == 0 && !state.hot) beginRelease(state) else null
        } ?: return
        release(reg, state, pending)
    }

    // 调用方持有短锁；先发布门闩，防止新 load 抢在旧 releaser 执行前加载。
    private fun beginRelease(state: State): CompletableDeferred<Unit>? {
        if (state.pendingRelease != null ||
            (!state.loaded && state.loadingRevision != state.revision)
        ) return null
        state.revision++
        state.loaded = false
        state.refCount = 0
        return CompletableDeferred<Unit>().also { state.pendingRelease = it }
    }

    private fun release(reg: Registration, state: State, pending: CompletableDeferred<Unit>) {
        try {
            reg.releaser()
        } catch (e: Exception) {
            FileLogger.e(TAG, "${reg.label}: release failed", e)
        } finally {
            synchronized(state.lock) {
                if (state.pendingRelease === pending) state.pendingRelease = null
            }
            pending.complete(Unit)
        }
    }

    /** 标记模型为常驻（HOT），[onTrimMemory] 和引用归零不会释放它。 */
    fun keepWarm(id: String) {
        states[id]?.let { state -> synchronized(state.lock) { state.hot = true } }
    }

    /** 取消常驻标记，允许引用归零时释放。 */
    fun releaseWarm(id: String) {
        states[id]?.let { state -> synchronized(state.lock) { state.hot = false } }
    }

    /** 查询模型是否已加载。 */
    fun isLoaded(id: String): Boolean =
        states[id]?.let { state -> synchronized(state.lock) { state.loaded } } ?: false

    /** 返回所有已加载模型及其常驻状态。 */
    fun getLoadedModels(): Map<String, Boolean> = buildMap {
        states.forEach { (id, state) ->
            synchronized(state.lock) { if (state.loaded) put(id, state.hot) }
        }
    }

    /**
     * 响应系统内存压力。
     * [ComponentCallbacks2.TRIM_MEMORY_MODERATE] 及以上释放所有非 HOT 模型。
     */
    fun onTrimMemory(level: Int) {
        if (level < ComponentCallbacks2.TRIM_MEMORY_MODERATE) return
        states.forEach { (id, state) ->
            val reg = registry[id] ?: return@forEach
            val pending = synchronized(state.lock) {
                if (!state.hot) beginRelease(state) else null
            } ?: return@forEach
            release(reg, state, pending)
        }
    }

    private val trimCallbacks = object : ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
            this@ModelRuntime.onTrimMemory(level)
        }

        override fun onLowMemory() {
            onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        }

        override fun onConfigurationChanged(newConfig: Configuration) {}
    }
}

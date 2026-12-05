package com.kingzcheung.xime.association

import android.content.Context
import com.kingzcheung.xime.model.ModelRuntime
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

object AssociationManager {
    private const val TAG = "AssociationManager"

    // 每累计这么多次输入记录就异步落盘一次，避免进程被杀时丢失用户词频
    private const val SAVE_EVERY_RECORDS = 20

    @Volatile
    private var isInitialized = false
    private val mutex = Mutex()
    private val stateLock = Any()
    private var epoch = 0L
    private var pendingRelease: CompletableDeferred<Unit>? = null

    @Volatile
    private var fusionEngine: NgramFusionEngine? = null

    @Volatile
    private var context: Context? = null

    private val pendingRecords = AtomicInteger(0)

    // 落盘专用作用域：release 之后保存任务仍要跑完，所以不能绑定任何会被取消的作用域
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun initialize(ctx: Context): Boolean = initialize(ctx, null)

    private suspend fun initialize(ctx: Context, expectedEpoch: Long?): Boolean = withContext(Dispatchers.IO) {
        // 必须转成 applicationContext：本对象是进程级单例，直接持有传入的 Context
        // 会把 InputMethodService / Activity 钉在内存里（服务重建后旧实例永不回收）。
        // 应用上下文与进程同生命周期，不会泄漏。
        val appContext = ctx.applicationContext
        val initializationEpoch = synchronized(stateLock) {
            if (expectedEpoch != null && epoch != expectedEpoch) return@withContext false
            if (isInitialized) return@withContext true
            context = appContext
            epoch
        }

        mutex.withLock {
            while (true) {
                val pending = synchronized(stateLock) {
                    if (epoch != initializationEpoch) return@withContext false
                    if (isInitialized) return@withContext true
                    pendingRelease
                } ?: break
                pending.await()
            }
            var acquired = false
            var published = false
            try {
                val engine = NgramFusionEngine(appContext)

                // register 对重复 id 直接跳过，loader 会被永久持有，只能捕获应用上下文
                ModelRuntime.register(
                    id = "predictive_text",
                    loader = { OnnxAssociationEngine.initialize(appContext) },
                    releaser = { OnnxAssociationEngine.release() },
                    label = "智能联想模型"
                )
                synchronized(stateLock) {
                    if (epoch != initializationEpoch) return@withContext false
                }
                val modelLoaded = ModelRuntime.load("predictive_text")
                acquired = modelLoaded
                FileLogger.i(TAG, "ModelRuntime.load(predictive_text) result: $modelLoaded")
                synchronized(stateLock) {
                    if (epoch != initializationEpoch) return@withContext false
                }
                val cacheInit = engine.initialize()
                FileLogger.i(TAG, "NgramFusionEngine init result: $cacheInit")

                synchronized(stateLock) {
                    if (epoch != initializationEpoch) return@withContext false
                    if (modelLoaded) {
                        ModelRuntime.keepWarm("predictive_text")
                        OnnxAssociationEngine.startWarmup()
                    }
                    // 先发布引擎，再置位 isInitialized。
                    fusionEngine = engine
                    pendingRecords.set(0)
                    isInitialized = modelLoaded
                    published = true
                }
                FileLogger.i(TAG, "AssociationManager initialized: model=$modelLoaded, cache=$cacheInit")
                modelLoaded
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FileLogger.e(TAG, "Failed to initialize AssociationManager: ${e.message}", e)
                false
            } finally {
                // release 可能早于 Runtime.load 开始；丢弃任务仍需归还迟到取得的引用。
                if (acquired && !published) {
                    ModelRuntime.releaseWarm("predictive_text")
                    ModelRuntime.unload("predictive_text")
                }
            }
        }
    }

    suspend fun predict(contextText: String, topK: Int = 20): List<AssociationCandidate> = withContext(Dispatchers.Default) {
        if (!ensureReady()) {
            return@withContext emptyList()
        }
        val engine = fusionEngine ?: return@withContext emptyList()

        try {
            val modelCandidates = OnnxAssociationEngine.predict(contextText, topK * 2)
            if (modelCandidates.isEmpty()) {
                return@withContext emptyList()
            }

            engine.fuseCandidates(modelCandidates, contextText).take(topK)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FileLogger.e(TAG, "Prediction failed: ${e.message}", e)
            emptyList()
        }
    }

    /**
     * 保证管理器与模型都处于可用状态，只在这一处处理"未就绪"：
     * 1. 管理器未初始化 -> 用已记录的应用上下文初始化；
     * 2. :inference 进程被系统回收（空闲回收是设计内行为，同 AsrInferenceService 的
     *    空闲释放）后，OnnxAssociationEngine 检测到失联会重置自身状态，而本类的
     *    isInitialized 仍为 true。必须按引擎状态重载（重新 bind + loadModel），
     *    否则联想会永远撞上引擎的 "Engine not initialized" 空转。
     * 重载放在互斥锁内，避免并发预测同时触发多次加载。
     */
    private suspend fun ensureReady(): Boolean {
        if (!isInitialized) {
            val (saved, recoveryEpoch) = synchronized(stateLock) { context to epoch }
            if (saved == null) {
                FileLogger.w(TAG, "Context is null, cannot initialize")
                return false
            }
            if (!initialize(saved, recoveryEpoch)) {
                FileLogger.e(TAG, "Initialization failed, returning empty list")
                return false
            }
        }

        if (!OnnxAssociationEngine.isInitialized()) {
            val reloadEpoch = synchronized(stateLock) { epoch }
            val reloaded = mutex.withLock {
                synchronized(stateLock) {
                    if (!isInitialized || epoch != reloadEpoch || pendingRelease != null) return@withLock false
                }
                val loaded = OnnxAssociationEngine.isInitialized() || ModelRuntime.load("predictive_text")
                val current = synchronized(stateLock) { isInitialized && epoch == reloadEpoch }
                if (loaded && !current) ModelRuntime.unload("predictive_text")
                loaded && current
            }
            if (!reloaded) {
                FileLogger.e(TAG, "Reload predictive_text failed after service reclaim")
                return false
            }
        }
        return true
    }

    fun recordInput(text: String) {
        if (!isInitialized) return
        val engine = fusionEngine ?: return
        engine.recordUserInput(text)

        if (pendingRecords.incrementAndGet() >= SAVE_EVERY_RECORDS) {
            pendingRecords.set(0)
            ioScope.launch { engine.saveCache() }
        }
    }

    suspend fun saveUserData() {
        fusionEngine?.saveCache()
    }

    fun getCacheSize(): Int {
        return if (isInitialized) fusionEngine?.getCacheSize() ?: 0 else 0
    }

    fun isInitialized(): Boolean = isInitialized

    fun release() {
        val (engine, pending) = synchronized(stateLock) {
            epoch++
            isInitialized = false
            context = null
            if (pendingRelease != null) return
            val pending = CompletableDeferred<Unit>().also { pendingRelease = it }
            (fusionEngine.also { fusionEngine = null }) to pending
        }
        try {
            ModelRuntime.releaseWarm("predictive_text")
            ModelRuntime.unload("predictive_text")
            if (engine != null) ioScope.launch { engine.saveCache() }
        } finally {
            synchronized(stateLock) {
                if (pendingRelease === pending) pendingRelease = null
            }
            pending.complete(Unit)
        }
    }
}

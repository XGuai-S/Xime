package com.kingzcheung.xime.association

import android.content.Context
import com.kingzcheung.xime.model.ModelRuntime
import com.kingzcheung.xime.model.ModelStorage
import com.kingzcheung.xime.service.InferenceClient
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object OnnxAssociationEngine {
    private const val TAG = "OnnxAssociationEngine"
    private val stateLock = Any()
    private val operationMutex = Mutex()
    private var epoch = 0L

    @Volatile
    private var isInitialized = false
    @Volatile
    private var warmupStarted = false
    private val warmupJob = SupervisorJob()
    private val warmupScope = CoroutineScope(Dispatchers.Default + warmupJob)
    private var inferenceClient: InferenceClient? = null

    // 卸载专用作用域：不能用 warmupScope，release 会对它 cancelChildren，把卸载任务一并取消。
    private val unloadScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile
    private var pendingUnload: Job? = null

    suspend fun initialize(context: Context): Boolean {
        val initializationEpoch = synchronized(stateLock) {
            if (isInitialized) return true
            epoch
        }
        // 单例长期持有 loader 与 InferenceClient：只用应用上下文，避免钉住已销毁的输入法服务
        val appContext = context.applicationContext

        ModelRuntime.register(
            id = "predictive_text",
            loader = { initialize(appContext) },
            releaser = { release() },
            label = "智能联想模型"
        )

        val previousUnload = synchronized(stateLock) { pendingUnload }
        if (!awaitPendingUnload(previousUnload, 3_000L) {
                FileLogger.w(TAG, "上一次模型卸载超过 3s 未结束，本次不加载")
            }
        ) return false
        synchronized(stateLock) {
            if (epoch != initializationEpoch || pendingUnload !== previousUnload) return false
        }

        return operationMutex.withLock {
            synchronized(stateLock) {
                if (epoch != initializationEpoch || pendingUnload !== previousUnload) return false
                if (isInitialized) return true
            }
            var client: InferenceClient? = null
            var loaded = false
            try {
                // 模型 id 由设置决定，支持 small/base 等多版本共存切换
                val modelId = SettingsPreferences.getPredictionSelectedModel(appContext)
                val modelDir = ModelStorage.getModelDir(appContext, modelId)
                modelDir.mkdirs()
                // 兼容旧版：把旧路径模型迁移到统一目录。
                ModelStorage.migrateLegacyForModel(appContext, modelId)

                val filesToCheck = listOf("vocab.json", "model_int8_dynamic.onnx")
                for (fileName in filesToCheck) {
                    val file = com.kingzcheung.xime.model.ModelPaths.child(modelDir, fileName)
                    if (!file.isFile) {
                        FileLogger.e(TAG, "$fileName not found at ${file.absolutePath}")
                        return false
                    }
                    FileLogger.d(TAG, "$fileName exists: ${file.length()} bytes")
                }
                val modelFile = com.kingzcheung.xime.model.ModelPaths.child(modelDir, "model_int8_dynamic.onnx")
                val vocabFile = com.kingzcheung.xime.model.ModelPaths.child(modelDir, "vocab.json")
                FileLogger.d(TAG, "Using model: ${modelFile.name} (${modelFile.length()} bytes)")
                val newClient = InferenceClient(appContext)
                client = newClient
                newClient.onDisconnected = {
                    synchronized(stateLock) {
                        if (inferenceClient === newClient) {
                            epoch++
                            isInitialized = false
                            ModelRuntime.markUnloaded("predictive_text")
                        }
                    }
                }
                val oldClient = synchronized(stateLock) {
                    if (epoch != initializationEpoch) return false
                    inferenceClient.also { inferenceClient = newClient }
                }
                // 只解绑被替换的实例；不在短锁内调用 Android 绑定 API。
                oldClient?.unbind()
                if (!newClient.ensureBound()) {
                    FileLogger.e(TAG, "Failed to bind to InferenceService")
                    return false
                }
                synchronized(stateLock) {
                    if (epoch != initializationEpoch || inferenceClient !== newClient) return false
                }
                if (!newClient.loadModel(
                        InferenceClient.MODEL_PREDICTION,
                        modelFile.absolutePath,
                        vocabFile.absolutePath
                    )
                ) {
                    FileLogger.e(TAG, "Failed to load prediction model in inference process")
                    return false
                }

                loaded = synchronized(stateLock) {
                    if (epoch != initializationEpoch || inferenceClient !== newClient ||
                        !ModelRuntime.markLoaded("predictive_text")
                    ) return@synchronized false
                    isInitialized = true
                    true
                }
                if (loaded) FileLogger.i(TAG, "Prediction model loaded via IPC")
                loaded
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FileLogger.e(TAG, "Failed to initialize prediction: ${e.message}", e)
                false
            } finally {
                if (!loaded) client?.let { release(it) }
            }
        }
    }

    suspend fun predict(inputText: String, topK: Int = 20): List<AssociationCandidate> = withContext(Dispatchers.Default) {
        val client = synchronized(stateLock) { if (isInitialized) inferenceClient else null }
        if (client == null) {
            FileLogger.e(TAG, "Engine not initialized")
            return@withContext emptyList()
        }

        // 服务进程被系统回收（设计内行为）后 binder 失效：这里必须重置本地
        // "已初始化"假象，否则联想将永远空转（无法重新 bind + loadModel）。
        // 重置后由 AssociationManager.predict 的引擎状态守卫检测到并按需
        // 重新加载（ModelRuntime.load → 本类 initialize），实现自愈。
        if (!client.isBound()) {
            FileLogger.w(TAG, "InferenceService not bound, resetting engine state for recovery")
            release(client)
            return@withContext emptyList()
        }

        try {
            val result = client.predict(inputText, topK)
            if (!client.isBound()) {
                release(client)
                return@withContext emptyList()
            }
            synchronized(stateLock) {
                if (isInitialized && inferenceClient === client) result else emptyList()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FileLogger.e(TAG, "Prediction failed: ${e.message}", e)
            emptyList()
        }
    }

    fun startWarmup() {
        val job = synchronized(stateLock) {
            if (!isInitialized || warmupStarted) return
            val client = inferenceClient ?: return
            warmupStarted = true
            warmupScope.launch(start = CoroutineStart.LAZY) {
                try {
                    client.predict("，", 5)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FileLogger.w(TAG, "Warmup prediction failed (non-fatal): ${e.message}")
                }
            }
        }
        job.start()
    }

    fun release() = release(null)

    private fun release(expectedClient: InferenceClient?) {
        val job = synchronized(stateLock) {
            if (expectedClient != null && inferenceClient !== expectedClient) return
            epoch++
            isInitialized = false
            warmupJob.cancelChildren()
            warmupStarted = false
            val oldClient = inferenceClient
            inferenceClient = null
            val previousUnload = pendingUnload
            val nextUnload = if (oldClient != null) {
                unloadScope.launch(start = CoroutineStart.LAZY) {
                    previousUnload?.join()
                    operationMutex.withLock {
                        try {
                            oldClient.unloadModel(InferenceClient.MODEL_PREDICTION)
                        } catch (e: Exception) {
                            FileLogger.w(TAG, "Prediction unload failed: ${e.message}")
                        } finally {
                            oldClient.unbind()
                        }
                    }
                }.also { pendingUnload = it }
            } else null // 重复 release 保留仍在飞的栅栏。
            ModelRuntime.markUnloaded("predictive_text")
            nextUnload
        }
        // Binder 和操作锁都只在后台任务内等待，主线程 release 不等待卸载。
        job?.start()
        FileLogger.d(TAG, "Prediction model released")
    }

    fun isInitialized(): Boolean = isInitialized
}

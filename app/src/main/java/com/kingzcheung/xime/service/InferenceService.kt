package com.kingzcheung.xime.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import com.kingzcheung.xime.association.NativeOnnxEngine
import com.kingzcheung.xime.handwriting.HandwritingInference
import com.kingzcheung.xime.handwriting.HandwritingNativeEngine
import org.json.JSONObject
import java.io.File

/** `:inference` 空闲退出的纯判据，便于单测钉住边界（不依赖 Android 运行时）。 */
internal object InferenceIdlePolicy {
    fun shouldExit(idleMs: Long, stillLoaded: Boolean, idleDelayMs: Long): Boolean =
        idleMs >= idleDelayMs && !stillLoaded
}

class InferenceService : Service() {

    companion object {
        private const val TAG = "InferenceService"
        private const val MODEL_PREDICTION = "predictive_text"
        private const val MODEL_HANDWRITING = "handwriting"
        /** 模型全部卸载后多久退出 :inference 进程（毫秒）。 */
        private const val IDLE_EXIT_DELAY_MS = 60_000L
    }

    private var onnxLibsLoaded = false

    private var predictionVocab: Map<String, Int>? = null

    /** 最后一次使用模型的时间；:inference 是独立进程，模型卸载后进程仍驻留，
     *  空闲久了应主动退出把内存还给系统（同 :asr 的空闲回收策略）。 */
    @Volatile
    private var lastUseElapsed = android.os.SystemClock.elapsedRealtime()

    private val idleHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val idleExitRunnable: Runnable = object : Runnable {
        override fun run() {
            val idle = android.os.SystemClock.elapsedRealtime() - lastUseElapsed
            if (idle < IDLE_EXIT_DELAY_MS) {
                idleHandler.postDelayed(this, IDLE_EXIT_DELAY_MS - idle)
                return
            }
            // 仍持有模型说明有人在用（客户端没走 unloadModel），此时退出会打断推理，
            // 只做"已卸载后"的进程退出。
            val stillLoaded = runCatching { NativeOnnxEngine.isInitialized() }.getOrDefault(false) ||
                runCatching { HandwritingNativeEngine.isInitialized() }.getOrDefault(false)
            if (!InferenceIdlePolicy.shouldExit(idle, stillLoaded, IDLE_EXIT_DELAY_MS)) {
                Log.i(TAG, "idle exit skipped: model still loaded or not idle long enough")
                return
            }
            Log.i(TAG, "idle exit: releasing :inference process")
            // stopSelf 对「只被绑定」的服务不会终止进程——进程会变成 cached empty 继续驻留
            // （与 :asr 踩过的是同一个坑）。这里先释放 native 共享环境，再直接结束自己；
            // 客户端 onDisconnected + ensureEngineReady 会在下次调用时重新绑定并重载模型。
            runCatching { NativeOnnxEngine.releaseSharedEnv() }
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    private fun touchUse() {
        lastUseElapsed = android.os.SystemClock.elapsedRealtime()
        if (idleHandler.hasCallbacks(idleExitRunnable)) {
            idleHandler.removeCallbacks(idleExitRunnable)
        }
        idleHandler.postDelayed(idleExitRunnable, IDLE_EXIT_DELAY_MS)
    }

    private val binder = object : IInferenceService.Stub() {

        override fun loadModel(modelId: String, modelPath: String, extraPath: String): Boolean {
            // 加载也算一次使用：否则"只加载不预测"时永远不会排期空闲检查。
            touchUse()
            return try {
                when (modelId) {
                    MODEL_PREDICTION -> loadPredictionModel(modelPath, extraPath)
                    MODEL_HANDWRITING -> loadHandwritingModel(modelPath, extraPath)
                    else -> {
                        Log.e(TAG, "Unknown modelId: $modelId")
                        false
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "loadModel($modelId) failed", e)
                false
            }
        }

        override fun unloadModel(modelId: String) {
            touchUse()
            try {
                when (modelId) {
                    MODEL_PREDICTION -> synchronized(predictionLock) {
                        NativeOnnxEngine.release()
                        predictionVocab = null
                    }
                    MODEL_HANDWRITING -> synchronized(handwritingLock) {
                        HandwritingNativeEngine.release()
                        HandwritingInference.clearChars()
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "unloadModel($modelId) failed", e)
            }
        }

        override fun isModelLoaded(modelId: String): Boolean {
            return try {
                when (modelId) {
                    MODEL_PREDICTION -> NativeOnnxEngine.isInitialized()
                    MODEL_HANDWRITING -> HandwritingNativeEngine.isInitialized()
                    else -> false
                }
            } catch (e: Exception) {
                false
            }
        }

        override fun predict(modelId: String, text: String, topK: Int): MutableList<String> {
            if (modelId != MODEL_PREDICTION) return mutableListOf()
            touchUse()
            // 模型未加载时（如进程重启后客户端状态未同步）直接返回空，
            // 避免在未初始化的 native 引擎上推理导致进程崩溃
            // 判定与推理必须同锁：binder 线程池并发，另一线程的 unload/重载会在两步之间
            // 释放 ORT session，推理落到已释放的 native 对象上直接 SIGSEGV。
            val candidates = synchronized(predictionLock) {
                if (!NativeOnnxEngine.isInitialized()) {
                    Log.w(TAG, "predict called before model loaded, returning empty")
                    return mutableListOf()
                }
                NativeOnnxEngine.predict(text, topK)
            }
            val result = mutableListOf<String>()
            for (c in candidates) {
                result.add(c.text)
                result.add(c.score.toString())
            }
            return result
        }

        override fun recognizeHandwriting(modelId: String, points: FloatArray, strokePointCounts: IntArray, topK: Int): MutableList<String> {
            if (modelId != MODEL_HANDWRITING) return mutableListOf()
            // 模型未加载时（如进程重启后客户端状态未同步）直接返回空，
            // 避免在未初始化的 native 引擎上推理导致进程崩溃
            val strokes = HandwritingInference.decodeStrokes(points, strokePointCounts)
            // 同 predict：判定与识别同锁，防止并发 unload 释放 session
            val candidates = synchronized(handwritingLock) {
                if (!HandwritingNativeEngine.isInitialized()) {
                    Log.w(TAG, "recognizeHandwriting called before model loaded, returning empty")
                    return mutableListOf()
                }
                HandwritingInference.recognize(strokes, topK)
            }
            val result = mutableListOf<String>()
            for (c in candidates) {
                result.add(c.char)
                result.add(c.score.toString())
            }
            return result
        }

        override fun processAudioBytes(input: ByteArray, sampleRate: Int): ByteArray {
            // 16-bit PCM 必须成对读取：奇数长度输入原先会在 i+1 越界，
            // 异常又被客户端吞掉且无日志，表现为"本地推理静默失效"。
            if (input.size < 2 || input.size % 2 != 0) {
                if (input.size % 2 != 0) {
                    android.util.Log.w("InferenceService", "processAudioBytes: 奇数长度 ${input.size}，按原样返回")
                }
                return input
            }
            var maxSample = 0
            for (i in input.indices step 2) {
                val low = input[i].toInt() and 0xFF
                val high = input[i + 1].toInt()
                val sample = (high shl 8) or low
                val absSample = kotlin.math.abs(sample)
                if (absSample > maxSample) maxSample = absSample
            }

            if (maxSample == 0) return input

            val peak = maxSample.toFloat() / 32768.0f
            val gain = if (peak < 0.5f) {
                kotlin.math.min(4.0f, 0.5f / peak)
            } else {
                1.0f
            }

            if (gain <= 1.0f) return input

            val output = ByteArray(input.size)
            for (i in input.indices step 2) {
                val low = input[i].toInt() and 0xFF
                val high = input[i + 1].toInt()
                var sample = ((high shl 8) or low).toShort().toFloat() * gain
                sample = sample.coerceIn(-32768f, 32767f)
                val s = sample.toInt()
                output[i] = (s and 0xFF).toByte()
                output[i + 1] = ((s shr 8) and 0xFF).toByte()
            }
            return output
        }
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onDestroy() {
        idleHandler.removeCallbacks(idleExitRunnable)
        NativeOnnxEngine.releaseSharedEnv()
        super.onDestroy()
    }

    private fun loadOnnxLibs(): Boolean {
        if (onnxLibsLoaded) return true
        val success = NativeOnnxEngine.loadNativeLibrary(this)
        onnxLibsLoaded = success
        return success
    }

    /** 联想 / 手写 native session 的生命周期锁：加载、释放、推理互斥。 */
    private val predictionLock = Any()
    private val handwritingLock = Any()

    private fun loadPredictionModel(modelPath: String, vocabPath: String): Boolean =
        synchronized(predictionLock) { loadPredictionModelLocked(modelPath, vocabPath) }

    private fun loadHandwritingModel(modelPath: String, charIndexPath: String): Boolean =
        synchronized(handwritingLock) { loadHandwritingModelLocked(modelPath, charIndexPath) }

    private fun loadPredictionModelLocked(modelPath: String, vocabPath: String): Boolean {
        if (!loadOnnxLibs()) return false

        val vocabFile = File(vocabPath)
        if (!vocabFile.exists()) {
            Log.e(TAG, "Vocab file not found: $vocabPath")
            return false
        }
        val vocabText = vocabFile.readText()
        val vocabJson = JSONObject(vocabText)
        val vocabMap = when {
            vocabJson.has("model") -> vocabJson.getJSONObject("model").getJSONObject("vocab")
            vocabJson.has("vocab") -> vocabJson.getJSONObject("vocab")
            else -> vocabJson
        }
        val vocab = vocabMap.keys().asSequence().associateWith { vocabMap.getInt(it) }
        predictionVocab = vocab

        val modelFile = File(modelPath)
        if (!modelFile.exists()) {
            Log.e(TAG, "Model file not found: $modelPath")
            return false
        }

        // 先释放旧 session：切换联想模型（small/base）或重复加载时，
        // 避免 ORT 双 session 并存导致内存峰值过高、进程被系统查杀
        if (NativeOnnxEngine.isInitialized()) {
            NativeOnnxEngine.release()
        }
        if (!NativeOnnxEngine.initialize(this, modelPath)) {
            Log.e(TAG, "NativeOnnxEngine.initialize failed")
            return false
        }
        NativeOnnxEngine.initVocab(vocab)
        Log.i(TAG, "Prediction model loaded: ${vocab.size} vocab")
        return true
    }

    private fun loadHandwritingModelLocked(modelPath: String, charIndexPath: String): Boolean {
        if (!loadOnnxLibs()) return false
        // 先释放旧 session：重复加载时避免 ORT 双 session 并存推高内存（同联想模型）
        if (HandwritingNativeEngine.isInitialized()) {
            HandwritingNativeEngine.release()
            HandwritingInference.clearChars()
        }
        if (!HandwritingNativeEngine.initialize(this, modelPath)) {
            Log.e(TAG, "HandwritingNativeEngine.initialize failed")
            return false
        }
        // idx→汉字词表在本进程加载，客户端只收最终候选字
        if (!HandwritingInference.loadCharIndex(charIndexPath)) {
            HandwritingNativeEngine.release()
            return false
        }
        return true
    }
}

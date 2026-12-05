package com.kingzcheung.xime.speech

/**
 * JNI bridge to the self-implemented streaming zipformer2 ASR
 * (libasr_jni.so). Reference algorithm: sherpa-onnx (Apache-2.0);
 * feature extraction: kaldi-native-fbank (Apache-2.0).
 */
object AsrNative {
    /** 库是否加载成功。缺失时所有调用方应走"不可用"分支，而不是让进程崩溃。 */
    @Volatile
    var available: Boolean = false
        private set

    /** 最近一次加载失败原因（排查用）。 */
    @Volatile
    var loadError: String? = null
        private set

    init {
        // 静态 init 抛 UnsatisfiedLinkError 会变成 ExceptionInInitializerError（Error），
        // 调用方的 catch(Exception) 捕不到，:asr 进程会直接崩溃。这里吞掉并标记不可用，
        // 与 NativeOnnxEngine / HandwritingNativeEngine 的懒加载策略保持一致。
        available = try {
            System.loadLibrary("asr_jni")
            true
        } catch (e: UnsatisfiedLinkError) {
            loadError = e.message ?: "asr_jni 加载失败"
            android.util.Log.e("AsrNative", "libasr_jni 加载失败", e)
            false
        }
    }

    external fun nativeCreate(
        encoder: String,
        decoder: String,
        joiner: String,
        tokens: String
    ): Long

    external fun nativeReset(handle: Long)

    external fun nativeAcceptPcm(handle: Long, pcm: ByteArray)

    external fun nativeGetPartial(handle: Long): String

    external fun nativeFinalize(handle: Long): String

    external fun nativeRelease(handle: Long)
}

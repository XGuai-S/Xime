package com.kingzcheung.xime.ai.network

import com.kingzcheung.xime.RepoFiles
import okhttp3.Call
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class AiRequestCancellationTest {

    private fun blockingCall(
        executeStarted: CountDownLatch,
        cancelGate: CountDownLatch,
    ): Call = mock<Call>().also { call ->
        whenever(call.execute()).thenAnswer {
            executeStarted.countDown()
            cancelGate.await(5, TimeUnit.SECONDS)
            throw IOException("Canceled")
        }
        whenever(call.cancel()).thenAnswer {
            cancelGate.countDown()
            Unit
        }
    }

    @Test
    fun `cancel interrupts only calls owned by this request scope`() {
        val firstScope = AiRequestCancellation()
        val secondScope = AiRequestCancellation()
        val firstStarted = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val firstCancelGate = CountDownLatch(1)
        val secondCancelGate = CountDownLatch(1)
        val firstCall = blockingCall(firstStarted, firstCancelGate)
        val secondCall = blockingCall(secondStarted, secondCancelGate)
        val firstFailure = AtomicReference<Throwable?>()
        val secondFailure = AtomicReference<Throwable?>()
        val firstThread = Thread {
            runCatching { firstScope.execute(firstCall) }.onFailure(firstFailure::set)
        }
        val secondThread = Thread {
            runCatching { secondScope.execute(secondCall) }.onFailure(secondFailure::set)
        }

        firstThread.start()
        secondThread.start()
        assertTrue(firstStarted.await(2, TimeUnit.SECONDS))
        assertTrue(secondStarted.await(2, TimeUnit.SECONDS))

        firstScope.cancel()
        firstThread.join(2_000)

        assertFalse("取消一个 pipeline 应解除它自己的 OkHttp 请求", firstThread.isAlive)
        verify(firstCall).cancel()
        verify(secondCall, never()).cancel()

        secondScope.cancel()
        secondThread.join(2_000)
        assertFalse(secondThread.isAlive)
        verify(secondCall).cancel()
        assertTrue(firstFailure.get() is IOException)
        assertTrue(secondFailure.get() is IOException)
    }

    @Test
    fun `already cancelled scope rejects and cancels later calls`() {
        val scope = AiRequestCancellation()
        val started = CountDownLatch(1)
        val cancelGate = CountDownLatch(1)
        val call = blockingCall(started, cancelGate)
        scope.cancel()

        val result = runCatching { scope.execute(call) }

        assertTrue(result.exceptionOrNull() is IOException)
        verify(call).cancel()
        verify(call, never()).execute()
    }

    @Test
    fun `cancellation is distinguishable from ordinary network failure`() {
        val scope = AiRequestCancellation()
        scope.cancel()
        val raised = runCatching { scope.execute(mock<Call>()) }.exceptionOrNull()
        assertTrue("取消必须抛专门的取消类型", raised is RequestCancelledException)
        assertTrue("仍需保持 IOException 语义（调用方按 IO 失败保底处理）", raised is IOException)
        assertTrue("取消后可查询状态", scope.isCancelled)

        val healthy = AiRequestCancellation()
        assertFalse("未取消时状态为 false", healthy.isCancelled)
    }

    @Test
    fun `voice controller treats request cancellation as silent cancellation`() {
        val controller = RepoFiles.file(
            "src/main/java/com/kingzcheung/xime/ai/ime/VoiceController.kt",
        ).readText()
        // 取消由 RequestCancelledException 表达；只判 CancellationException 会让
        // DICTATE 取消后仍把降级文本上屏、其他意图弹错误提示。
        assertTrue(
            "取消判定必须同时覆盖两种形态",
            "err is CancellationException || err is RequestCancelledException" in controller,
        )
        assertFalse("不得再有只判 CancellationException 的失败分支", "if (err is CancellationException) return" in controller)
    }

    @Test
    fun `pipeline engine rethrows coroutine cancellation before result failure`() {
        val engine = RepoFiles.file(
            "src/main/java/com/kingzcheung/xime/ai/network/AiPipelineEngine.kt",
        ).readText()
        // CancellationException 是 Exception 子类；先 catch Exception 会把取消转成
        // Result.failure，调用方误判为业务失败。
        assertTrue(
            "引擎必须在通用异常前显式重抛取消",
            "catch (e: kotlinx.coroutines.CancellationException) {" in engine,
        )
        // 每个 `catch (Exception) { Result.failure(...) }` 前面必须紧邻一个取消重抛块。
        val bareCatches = Regex("catch \\(e: Exception\\) \\{\\s*\\r?\\n\\s*Result\\.failure").findAll(engine)
            .count()
        val cancellationRethrows = Regex(
            "catch \\(e: kotlinx\\.coroutines\\.CancellationException\\) \\{\\s*\\r?\\n(?:\\s*//.*\\r?\\n)*\\s*throw e\\s*\\r?\\n\\s*\\}",
        ).findAll(engine).count()
        assertTrue(
            "取消重抛块数量应覆盖所有通用 catch（got $cancellationRethrows vs $bareCatches）",
            cancellationRethrows >= bareCatches,
        )
    }

    @Test
    fun `asr paths preserve cancellation and never salvage a cancelled utterance`() {
        val volc = RepoFiles.file(
            "src/main/java/com/kingzcheung/xime/ai/network/asr/VolcengineSaucAsrClient.kt",
        ).readText()
        // finishAndAwaitFinal 的 catch(Throwable) 会把取消当成超时并可能返回残句成功结果。
        assertTrue(
            "Volc 尾包等待必须先重抛取消",
            "catch (e: kotlinx.coroutines.CancellationException)" in volc,
        )
        assertTrue(
            "取消路径不得退回 salvage 成功",
            !Regex("catch \\(e: kotlinx\\.coroutines\\.CancellationException\\)[^}]*Result\\.success")
                .containsMatchIn(volc),
        )
        // Gemini 的快速回退同样不能把取消改写成 wsAttempt 的异常。
        val engine = RepoFiles.file(
            "src/main/java/com/kingzcheung/xime/ai/network/AiPipelineEngine.kt",
        ).readText()
        assertTrue(
            "Gemini 回退前需单独重抛取消",
            Regex("catch \\(e: kotlinx\\.coroutines\\.CancellationException\\) \\{\\s*\\r?\\n\\s*//[^\\n]*\\r?\\n\\s*throw e")
                .containsMatchIn(engine),
        )
    }

    @Test
    fun `prewarm reuses one shared client instead of building per call`() {
        val engine = RepoFiles.file(
            "src/main/java/com/kingzcheung/xime/ai/network/AiPipelineEngine.kt",
        ).readText()
        assertTrue("预检需复用共享客户端", "warmHttpClient" in engine)
        // prewarm 区域不得再出现 newBuilder().build() 的逐次构造。
        val prewarm = engine.substringAfter("if (originsToWarm.isEmpty()) return@withContext")
            .substringBefore("fun prewarmLiveStreamingIfNeeded")
        assertFalse(
            "预检区不得逐次新建 OkHttpClient",
            "httpClient.newBuilder()" in prewarm,
        )
    }

    @Test
    fun `microphone gate is released when prestart recording fails`() {
        val manager = RepoFiles.file(
            "src/main/java/com/kingzcheung/xime/speech/SpeechRecognitionManager.kt",
        ).readText()
        val prestart = manager.substringAfter("fun startPreStart()")
            .substringBefore("fun cancelPreStart()")
        assertTrue("startRecording 必须在 try 内", "try {" in prestart)
        assertTrue("失败需释放闸门", prestart.contains("MicCaptureGate.release(MIC_OWNER)"))
        assertTrue("失败需释放 AudioRecord", prestart.contains("record.release()"))
    }

    @Test
    fun `voice pipeline and both cancellation entrypoints are wired to request scope`() {
        val engine = RepoFiles.file("src/main/java/com/kingzcheung/xime/ai/network/AiPipelineEngine.kt").readText()
        val controller = RepoFiles.file("src/main/java/com/kingzcheung/xime/ai/ime/VoiceController.kt").readText()
        val bubble = RepoFiles.file("src/main/java/com/kingzcheung/xime/ai/bubble/XimeBubbleService.kt").readText()

        assertTrue(
            "processVoiceAudio / runTextTransform / runJevCopilot must install scoped cancellation contexts",
            Regex("requestCancellationContext\\.asContextElement\\(requestCancellation\\)").findAll(engine).count() == 3,
        )
        assertTrue("blocking OkHttp calls must pass through the request tracker", "private fun executeHttpCall(call: Call)" in engine)
        assertTrue("IME cancellation must cancel network calls", "activePipelineRequestCancellation?.cancel()" in controller)
        assertTrue("bubble cancellation must cancel network calls", "activePipelineRequestCancellation?.cancel()" in bubble)
        assertTrue(
            "all IME activePipelineJob network calls must pass their token",
            Regex("requestCancellation = requestCancellation").findAll(controller).count() == 6,
        )
        assertTrue("bubble must pass its invocation token to the engine", "requestCancellation = requestCancellation" in bubble)
    }
}

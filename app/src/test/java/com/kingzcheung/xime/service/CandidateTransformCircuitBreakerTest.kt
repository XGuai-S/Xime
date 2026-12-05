package com.kingzcheung.xime.service

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import com.kingzcheung.xime.plugin.core.js.CandidateTransformCandidate
import com.kingzcheung.xime.plugin.core.js.CandidateTransformItem
import com.kingzcheung.xime.plugin.core.js.CandidateTransformOutcome
import com.kingzcheung.xime.plugin.core.js.CandidateTransformRequest
import com.kingzcheung.xime.plugin.core.js.JsScriptRuntime
import com.kingzcheung.xime.plugin.core.model.PluginCapabilities
import com.kingzcheung.xime.plugin.core.model.PluginInfo
import com.kingzcheung.xime.plugin.core.runtime.PluginManager
import com.kingzcheung.xime.plugin.core.runtime.loader.LoadedPluginInfo
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.settings.KeysConfigHelper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@RunWith(Parameterized::class)
class CandidateTransformCircuitBreakerTest(private val entry: Entry) {
    enum class Entry { QWERTY_RESULT, QWERTY_DIRECT, T9 }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun entries(): List<Array<Entry>> = Entry.entries.map { arrayOf(it) }
    }

    @get:Rule
    val temp = TemporaryFolder()

    private val service = mock(XimeInputMethodService::class.java)
    private val events = mock(PluginEventDispatcher::class.java)
    private val state = mutableStateOf(InputUIState(currentSchemaId = "breaker-full"))
    private val coordinator = CandidateTransformCoordinator(service)
    private val loaded = PluginManager.loadedPluginsFlow as MutableStateFlow<Map<String, LoadedPluginInfo>>
    private val contextField = PluginManager::class.java.getDeclaredField("frameworkContext").apply {
        isAccessible = true
    }
    private val bindingsField = KeysConfigHelper::class.java.getDeclaredField("_schemaSectionBindings").apply {
        isAccessible = true
    }
    private val typesField = KeysConfigHelper::class.java.getDeclaredField("_sectionTypes").apply {
        isAccessible = true
    }
    private var previousContext: Any? = null
    private var previousBindings: Any? = null
    private var previousTypes: Any? = null
    private lateinit var previousLoaded: Map<String, LoadedPluginInfo>
    private lateinit var lastUsed: MutableMap<String, Long>
    private val result = RimeProcessResult(
        processed = true,
        committedText = "",
        inputText = "ni",
        preeditText = "nǐ",
        candidates = arrayOf(RimeCandidate("你", "nǐ"), RimeCandidate("拟", "nǐ")),
        isAsciiMode = false,
        hasNextPage = false,
        hasPrevPage = false,
    )
    private val success = CandidateTransformOutcome.Success(
        listOf(
            CandidateTransformItem(engineIndex = 1, text = null, comment = "覆盖"),
            CandidateTransformItem(engineIndex = null, text = "插件短语", comment = "注释"),
            CandidateTransformItem(engineIndex = 0, text = null, comment = null),
            CandidateTransformItem(engineIndex = null, text = "末尾短语", comment = null),
        )
    )

    @Before
    fun setUp() {
        previousContext = contextField.get(PluginManager)
        previousLoaded = loaded.value
        previousBindings = bindingsField.get(KeysConfigHelper)
        previousTypes = typesField.get(KeysConfigHelper)
        loaded.value = emptyMap()
        bindingsField.set(KeysConfigHelper, mapOf("breaker-full" to "qwerty", "breaker-t9" to "t9"))
        typesField.set(KeysConfigHelper, emptyMap<String, String>())
        whenever(service.uiState).thenReturn(state)
        whenever(service.pluginEvents).thenReturn(events)

        // 使用真实 touch 记账，且不启动 PluginManager 的后台回收协程。
        val application = mock(Application::class.java)
        whenever(application.filesDir).thenReturn(temp.root)
        val contextType = contextField.type
        val context = contextType.getDeclaredConstructor(Application::class.java).apply {
            isAccessible = true
        }.newInstance(application)
        contextType.getDeclaredMethod("initializeLifecycleManager").apply {
            isAccessible = true
        }.invoke(context)
        val lifecycle = contextType.getDeclaredMethod("getLifecycleManager").apply {
            isAccessible = true
        }.invoke(context)
        @Suppress("UNCHECKED_CAST")
        lastUsed = lifecycle.javaClass.getDeclaredField("lastUsedAtMs").apply {
            isAccessible = true
        }.get(lifecycle) as MutableMap<String, Long>
        contextField.set(PluginManager, context)
    }

    @After
    fun tearDown() {
        contextField.set(PluginManager, previousContext)
        loaded.value = previousLoaded
        bindingsField.set(KeysConfigHelper, previousBindings)
        typesField.set(KeysConfigHelper, previousTypes)
    }

    @Test
    fun `same runtime remains fused across repeated calls and metadata updates`() {
        val runtime = runtime(CandidateTransformOutcome.Failed)
        publish("first", runtime)
        repeat(3) { assertNull(invoke()) }
        whenever(runtime.transformCandidates(any())).thenReturn(success)
        publish("first", runtime, name = "Updated metadata")
        val second = runtime(success)
        loaded.value = loaded.value + ("second" to plugin("second", second))
        lastUsed.clear()

        repeat(5) { assertNull(invoke()) }

        verify(runtime, times(3)).transformCandidates(any())
        verifyNoInteractions(second)
        assertTrue(lastUsed.isEmpty())
    }

    @Test
    fun `same id with new runtime recovers after fuse and touches before calling`() {
        val original = runtime(CandidateTransformOutcome.Failed)
        publish("first", original)
        repeat(3) { assertNull(invoke()) }
        lastUsed.clear()
        val replacement = runtime(success)
        whenever(replacement.transformCandidates(any())).thenAnswer {
            assertTrue("active runtime must be touched before invocation", lastUsed.containsKey("first"))
            success
        }
        publish("first", replacement)

        assertSuccess(invoke())

        verify(original, times(3)).transformCandidates(any())
        verify(replacement).transformCandidates(any())
    }

    @Test
    fun `new runtime receives all three failures instead of inheriting partial count`() {
        val original = runtime(CandidateTransformOutcome.Failed)
        publish("first", original)
        repeat(2) { assertNull(invoke()) }
        val replacement = runtime(CandidateTransformOutcome.Failed)
        publish("first", replacement)

        repeat(5) { assertNull(invoke()) }

        verify(original, times(2)).transformCandidates(any())
        verify(replacement, times(3)).transformCandidates(any())
    }

    @Test
    fun `changing only plugin id clears a fused runtime`() {
        val runtime = runtime(CandidateTransformOutcome.Failed)
        publish("first", runtime)
        repeat(3) { assertNull(invoke()) }
        whenever(runtime.transformCandidates(any())).thenReturn(success)
        publish("second", runtime)

        assertSuccess(invoke())

        verify(runtime, times(4)).transformCandidates(any())
        assertTrue(lastUsed.containsKey("second"))
    }

    @Test
    fun `changing only plugin id clears the partial failure count`() {
        val runtime = runtime(CandidateTransformOutcome.Failed)
        publish("first", runtime)
        repeat(2) { assertNull(invoke()) }
        publish("second", runtime)

        repeat(5) { assertNull(invoke()) }

        verify(runtime, times(5)).transformCandidates(any())
    }

    @Test
    fun `reload restores both paths while switching paths alone keeps fuse`() {
        val alternate = if (entry == Entry.T9) Entry.QWERTY_RESULT else Entry.T9
        val original = runtime(CandidateTransformOutcome.Failed)
        publish("first", original)
        repeat(3) { assertNull(invoke()) }
        assertNull(invoke(alternate))
        val replacement = runtime(success)
        publish("first", replacement)

        assertSuccess(invoke(alternate), alternate)
        assertSuccess(invoke())

        verify(original, times(3)).transformCandidates(any())
        verify(replacement, times(2)).transformCandidates(any())
    }

    @Test
    fun `success clears consecutive failures for the same runtime`() {
        assertClearsFailures(success)
    }

    @Test
    fun `no response clears consecutive failures for the same runtime`() {
        assertClearsFailures(CandidateTransformOutcome.NoResponse)
    }

    @Test
    fun `short circuit guards remain effective after reload`() {
        val original = runtime(CandidateTransformOutcome.Failed)
        publish("first", original)
        repeat(3) { assertNull(invoke()) }
        val replacement = runtime(success)
        publish("first", replacement)

        assertNull(invoke(input = result.copy(isAsciiMode = true)))
        whenever(events.isCurrentEditorSensitive).thenReturn(true)
        assertNull(invoke())
        whenever(events.isCurrentEditorSensitive).thenReturn(false)
        if (entry != Entry.QWERTY_DIRECT) {
            assertNull(invoke(input = result.copy(inputText = "", candidates = emptyArray())))
        }
        if (entry != Entry.T9) {
            state.value = state.value.copy(currentSchemaId = "breaker-t9")
            assertNull(invoke())
            state.value = state.value.copy(currentSchemaId = "breaker-full")
        }
        loaded.value = mapOf(
            "undeclared" to plugin("undeclared", replacement, declared = false),
            "unloaded" to plugin("unloaded", null),
        )
        assertNull(invoke())
        verifyNoInteractions(replacement)

        publish("first", replacement)
        assertSuccess(invoke())
    }

    @Test
    fun `request and candidate mappings are preserved`() {
        val runtime = runtime(success)
        publish("first", runtime)

        assertSuccess(invoke())

        val request = argumentCaptor<CandidateTransformRequest>()
        verify(runtime).transformCandidates(request.capture())
        assertEquals("ni", request.firstValue.inputText)
        assertEquals("nǐ", request.firstValue.preedit)
        assertEquals(
            listOf(CandidateTransformCandidate("你", "nǐ"), CandidateTransformCandidate("拟", "nǐ")),
            request.firstValue.candidates,
        )
        assertFalse(request.firstValue.asciiMode)
    }

    @Test
    fun `late failure from old runtime cannot trip the replacement`() {
        assertLateOutcomeIsIgnored(CandidateTransformOutcome.Failed)
    }

    @Test
    fun `late success from old runtime cannot clear replacement failures`() {
        assertLateOutcomeIsIgnored(success)
    }

    @Test
    fun `late no response from old runtime cannot clear replacement failures`() {
        assertLateOutcomeIsIgnored(CandidateTransformOutcome.NoResponse)
    }

    private fun assertLateOutcomeIsIgnored(lateOutcome: CandidateTransformOutcome) {
        val alternate = if (entry == Entry.T9) Entry.QWERTY_RESULT else Entry.T9
        val original = runtime(CandidateTransformOutcome.Failed)
        publish("first", original)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        whenever(original.transformCandidates(any())).thenAnswer {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS)) { "old runtime was not released" }
            lateOutcome
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val pending = executor.submit<Any?> { invoke() }
            assertTrue("old runtime did not start", entered.await(5, TimeUnit.SECONDS))
            val replacement = runtime(CandidateTransformOutcome.Failed)
            publish("first", replacement)
            repeat(2) { assertNull(invoke(alternate)) }
            release.countDown()
            pending.get(5, TimeUnit.SECONDS)

            if (lateOutcome == CandidateTransformOutcome.Failed) {
                whenever(replacement.transformCandidates(any())).thenReturn(success)
                assertSuccess(invoke(alternate), alternate)
            } else {
                repeat(2) { assertNull(invoke(alternate)) }
            }
            verify(original).transformCandidates(any())
            verify(replacement, times(3)).transformCandidates(any())
        } finally {
            release.countDown()
            executor.shutdownNow()
            assertTrue("test worker did not terminate", executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    private fun assertClearsFailures(reset: CandidateTransformOutcome) {
        val runtime = runtime(CandidateTransformOutcome.Failed)
        publish("first", runtime)
        whenever(runtime.transformCandidates(any())).thenReturn(
            CandidateTransformOutcome.Failed, CandidateTransformOutcome.Failed, reset,
            CandidateTransformOutcome.Failed, CandidateTransformOutcome.Failed, success,
        )

        repeat(2) { assertNull(invoke()) }
        val resetResult = invoke()
        if (reset is CandidateTransformOutcome.Success) assertSuccess(resetResult) else assertNull(resetResult)
        repeat(2) { assertNull(invoke()) }
        assertSuccess(invoke())

        verify(runtime, times(6)).transformCandidates(any())
    }

    private fun runtime(outcome: CandidateTransformOutcome): JsScriptRuntime =
        mock(JsScriptRuntime::class.java).also {
            whenever(it.transformCandidates(any())).thenReturn(outcome)
        }

    private fun plugin(
        id: String,
        runtime: JsScriptRuntime?,
        name: String = id,
        declared: Boolean = true,
    ) = LoadedPluginInfo(
        PluginInfo(
            id = id, name = name, iconResId = 0, versionCode = 1, versionName = "1.0",
            path = temp.root.absolutePath, description = "Circuit breaker regression",
            capabilities = PluginCapabilities(candidateTransform = declared),
        ),
        runtime,
    )

    private fun publish(id: String, runtime: JsScriptRuntime, name: String = id) {
        loaded.value = mapOf(id to plugin(id, runtime, name))
    }

    private fun invoke(path: Entry = entry, input: RimeProcessResult = result): Any? = when (path) {
        Entry.QWERTY_RESULT -> coordinator.transformFor(input)
        Entry.QWERTY_DIRECT -> coordinator.transform(
            input.inputText, input.preeditText, input.candidates.toList(), input.isAsciiMode,
        )
        Entry.T9 -> coordinator.transformForT9(input)
    }

    private fun assertSuccess(actual: Any?, path: Entry = entry) {
        if (path == Entry.T9) {
            assertEquals(
                listOf(
                    T9CandidateInjection(1, PluginCandidateSnapshot("插件短语", "注释")),
                    T9CandidateInjection(0, PluginCandidateSnapshot("末尾短语", "")),
                ),
                actual,
            )
        } else {
            assertEquals(
                CandidateTransformResult(
                    listOf(
                        RimeCandidate("拟", "覆盖"), RimeCandidate("插件短语", "注释"),
                        RimeCandidate("你", "nǐ"), RimeCandidate("末尾短语", ""),
                    ),
                    listOf(
                        CandidateAction.engine(1), CandidateAction.plugin("插件短语"),
                        CandidateAction.engine(0), CandidateAction.plugin("末尾短语"),
                    ),
                ),
                actual,
            )
        }
    }
}

package com.kingzcheung.xime.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AsrBackendSelectionTest {
    @Test
    fun `online provider switch invalidates old backend`() {
        val old = AsrBackendSelection.key(useLocal = false, onlinePluginId = "asr-a", localModelId = null)
        val current = AsrBackendSelection.key(useLocal = false, onlinePluginId = "asr-b", localModelId = null)

        assertTrue(AsrBackendSelection.isStale(old, current))
    }

    @Test
    fun `switching engine mode invalidates old backend`() {
        val online = AsrBackendSelection.key(useLocal = false, onlinePluginId = "asr-a", localModelId = null)
        val local = AsrBackendSelection.key(useLocal = true, onlinePluginId = "", localModelId = "model-x")

        assertTrue(AsrBackendSelection.isStale(online, local))
    }

    @Test
    fun `local model switch invalidates backend but inactive selections do not`() {
        val selectedLocal = AsrBackendSelection.key(useLocal = true, onlinePluginId = "ignored-a", localModelId = "model-a")
        val anotherLocal = AsrBackendSelection.key(useLocal = true, onlinePluginId = "ignored-b", localModelId = "model-b")
        val sameOnline = AsrBackendSelection.key(useLocal = false, onlinePluginId = "asr-a", localModelId = "ignored-model")

        assertTrue(AsrBackendSelection.isStale(selectedLocal, anotherLocal))
        assertEquals(
            AsrBackendSelection.key(useLocal = false, onlinePluginId = "asr-a", localModelId = null),
            sameOnline,
        )
    }

    @Test
    fun `missing published key is not treated as stale and identical key is reused`() {
        val current = AsrBackendSelection.key(useLocal = false, onlinePluginId = "asr-a", localModelId = null)

        assertFalse(AsrBackendSelection.isStale(null, current))
        assertFalse(AsrBackendSelection.isStale(current, current))
    }
}

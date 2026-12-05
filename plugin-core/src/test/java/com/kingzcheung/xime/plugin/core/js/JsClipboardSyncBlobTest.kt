package com.kingzcheung.xime.plugin.core.js

import android.app.Application
import com.kingzcheung.xime.plugin.core.api.ClipboardProfile
import com.kingzcheung.xime.plugin.core.config.NoopPluginConfigStore
import com.kingzcheung.xime.plugin.core.model.PluginContext
import com.kingzcheung.xime.plugin.core.model.PluginInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigestSpi
import java.security.Provider
import java.security.Security

class JsClipboardSyncBlobTest {
    @get:Rule val tmp = TemporaryFolder()
    private val owner = "com.test.clipboard-blob"
    private val maxBytes = 20 * 1024 * 1024

    private fun withAdapter(
        store: ClipboardBlobTestStore? = ClipboardBlobTestStore(tmp.newFolder()),
        callback: String = "globalThis.failures = (globalThis.failures || 0) + 1;",
        block: (JsClipboardSyncPluginAdapter, JsScriptRuntime, ClipboardBlobTestStore?) -> Unit,
    ) {
        val dir = tmp.newFolder()
        File(dir, "main.js").writeText("""
            globalThis.plugin = {
              clipboardSync: {
                pull: function () { return globalThis.profile; },
                onPullError: function () { $callback }
              },
              setProfile: function (p) { globalThis.profile = p; },
              failures: function () { return globalThis.failures || 0; }
            };
        """.trimIndent())
        // runtime id 故意不同：句柄归属必须取 pluginInfo.id。
        val runtime = JsScriptRuntime("runtime-probe", dir, "main.js", NoopPluginConfigStore)
        try {
            assertTrue(runtime.load())
            val info = PluginInfo(id = owner, name = "test", description = "test", iconResId = 0,
                versionCode = 1, versionName = "1", path = File(dir, "main.js").path, type = "clipboard_sync")
            val adapter = JsClipboardSyncPluginAdapter(runtime,
                PluginContext(application = Application(), pluginInfo = info, configStore = NoopPluginConfigStore), store)
            block(adapter, runtime, store)
        } finally {
            runtime.close()
        }
    }

    private fun profile(id: Any? = null, vararg extra: Pair<String, Any?>): Map<String, Any?> =
        mapOf("type" to "image", "text" to "", "hasData" to true, "hash" to "", "dataBlobId" to id,
            "dataName" to "legacy.png", "size" to 1) + extra

    private fun failures(runtime: JsScriptRuntime) = (runtime.call("failures") as Number).toInt()

    @Test fun `owned blob becomes bytes and actual size then releases only that handle`() = withAdapter { adapter, runtime, store ->
        val bytes = byteArrayOf(0x89.toByte(), 0x50, 2, 3)
        val id = store!!.put(owner, bytes)
        val parallel = store.put(owner, byteArrayOf(9))
        runtime.call("setProfile", profile(id))
        val result = runBlocking { adapter.pull() }
        assertArrayEquals(bytes, result!!.data)
        assertEquals(bytes.size.toLong(), result.size)
        assertEquals(ClipboardProfile.sha256Hex(bytes), result.hash)
        assertEquals(listOf(owner), store.resolveOwners)
        assertEquals(listOf(id), store.releaseCalls)
        assertTrue(store.contains(parallel))
        assertEquals(0, store.releaseAllCalls)
        assertEquals(0, failures(runtime))
    }

    @Test fun `missing empty foreign and unavailable handles reject without releasing foreign data`() {
        for (kind in listOf("missing", "empty", "foreign", "no-bytes")) {
            withAdapter { adapter, runtime, store ->
                val foreign = store!!.put("foreign-owner", byteArrayOf(8))
                val value = when (kind) {
                    "missing" -> profile("unknown")
                    "empty" -> profile("")
                    "foreign" -> profile(foreign, "data" to byteArrayOf(1))
                    else -> profile(null)
                }
                runtime.call("setProfile", value)
                assertNull(kind, runBlocking { adapter.pull() })
                assertTrue(kind, store.releaseCalls.isEmpty())
                assertTrue(store.contains(foreign))
                assertEquals(1, failures(runtime))
            }
        }
        withAdapter(store = null) { adapter, runtime, _ ->
            runtime.call("setProfile", profile("unknown"))
            assertNull(runBlocking { adapter.pull() })
            assertEquals(1, failures(runtime))
        }
    }

    @Test fun `empty oversized and empty-profile owned blobs always release and notify`() {
        for (kind in listOf("empty", "large", "empty-profile")) {
            withAdapter { adapter, runtime, store ->
                val bytes = when (kind) { "empty" -> ByteArray(0); "large" -> ByteArray(maxBytes + 1); else -> byteArrayOf(1) }
                val id = store!!.put(owner, bytes)
                runtime.call("setProfile", profile(id, "hasData" to (kind != "empty-profile")))
                assertNull(kind, runBlocking { adapter.pull() })
                assertEquals(listOf(id), store.releaseCalls)
                assertEquals(1, failures(runtime))
                assertEquals(0, store.releaseAllCalls)
            }
        }
    }

    @Test fun `file growing after length check cannot bypass bounded read`() = withAdapter { adapter, runtime, store ->
        val id = store!!.put(owner, byteArrayOf(1))
        val actual = store.resolve(owner, id)!!
        store.nextFile = object : File(actual.path) {
            override fun length(): Long {
                val previous = super.length()
                outputStream().use { output ->
                    val chunk = ByteArray(64 * 1024)
                    repeat(maxBytes / chunk.size) { output.write(chunk) }
                    output.write(1)
                }
                return previous
            }
        }
        runtime.call("setProfile", profile(id))
        assertNull(runBlocking { adapter.pull() })
        assertEquals(listOf(id), store.releaseCalls)
        assertEquals(1, failures(runtime))
    }

    @Test fun `read failure releases owned blob`() = withAdapter { adapter, runtime, store ->
        val id = store!!.put(owner, byteArrayOf(1))
        val directory = tmp.newFolder()
        store.nextFile = object : File(directory.path) { override fun length() = 1L }
        runtime.call("setProfile", profile(id))
        assertNull(runBlocking { adapter.pull() })
        assertEquals(listOf(id), store.releaseCalls)
        assertEquals(1, failures(runtime))
    }

    class FailingSha256 : MessageDigestSpi() {
        override fun engineUpdate(input: Byte) {}
        override fun engineUpdate(input: ByteArray, offset: Int, len: Int) {}
        override fun engineDigest(): ByteArray = error("hash failed")
        override fun engineReset() {}
    }

    @Test fun `hash exception releases and notifies independently of release failure`() = withAdapter { adapter, runtime, store ->
        val id = store!!.put(owner, byteArrayOf(1))
        store.failRelease = true
        runtime.call("setProfile", profile(id))
        val provider = object : Provider("ClipboardFailingHash", 1.0, "test") {
            init { put("MessageDigest.SHA-256", FailingSha256::class.java.name) }
        }
        Security.insertProviderAt(provider, 1)
        try {
            assertNull(runBlocking { adapter.pull() })
        } finally {
            Security.removeProvider(provider.name)
        }
        assertEquals(listOf(id), store.releaseCalls)
        assertEquals(1, failures(runtime))
    }

    @Test fun `notification exception preserves null and release exception preserves accepted profile`() {
        withAdapter(callback = "throw new Error('notify failed');") { adapter, runtime, store ->
            val id = store!!.put(owner, ByteArray(0))
            runtime.call("setProfile", profile(id))
            assertNull(runBlocking { adapter.pull() })
            assertEquals(listOf(id), store.releaseCalls)
        }
        withAdapter { adapter, runtime, store ->
            val id = store!!.put(owner, byteArrayOf(1))
            store.failRelease = true
            runtime.call("setProfile", profile(id))
            assertNotNull(runBlocking { adapter.pull() })
            assertEquals(listOf(id), store.releaseCalls)
            assertEquals(0, failures(runtime))
        }
    }

    @Test fun `legacy bytes remain supported and null pull does not notify`() = withAdapter { adapter, runtime, _ ->
        val bytes = byteArrayOf(3, 4, 5)
        runtime.call("setProfile", profile(null, "data" to bytes, "size" to bytes.size))
        assertArrayEquals(bytes, runBlocking { adapter.pull() }!!.data)
        runtime.call("setProfile", null)
        assertNull(runBlocking { adapter.pull() })
        assertEquals(0, failures(runtime))
    }
}

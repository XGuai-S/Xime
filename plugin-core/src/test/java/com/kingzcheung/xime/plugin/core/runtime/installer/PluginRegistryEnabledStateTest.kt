package com.kingzcheung.xime.plugin.core.runtime.installer

import android.app.Application
import com.kingzcheung.xime.plugin.core.model.PluginInfo
import com.kingzcheung.xime.plugin.core.model.PluginSource
import com.kingzcheung.xime.plugin.core.model.TrustLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PluginRegistryEnabledStateTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var files: File
    private lateinit var application: Application
    private lateinit var registry: PluginRegistry

    @Before
    fun setUp() {
        files = temp.newFolder("files")
        application = applicationFor(files)
        registry = PluginRegistry(application)
    }

    @Test
    fun `enable persists the complete snapshot and survives reconstruction`() {
        assertSuccessfulToggle(initiallyEnabled = false)
    }

    @Test
    fun `disable persists the complete snapshot and survives reconstruction`() {
        assertSuccessfulToggle(initiallyEnabled = true)
    }

    private fun assertSuccessfulToggle(initiallyEnabled: Boolean) {
        val original = plugin("selected", initiallyEnabled)
        val other = plugin("other", true)
        registry.publishInstalledPlugin(original.id) { original }
        registry.publishInstalledPlugin(other.id) { other }

        assertTrue(registry.setPluginEnabled(original.id, !initiallyEnabled))

        val expected = original.copy(enabled = !initiallyEnabled)
        assertEquals(expected, registry.getPluginById(original.id))
        val restored = PluginRegistry(application)
        assertEquals(expected, restored.getPluginById(original.id))
        assertEquals(other, restored.getPluginById(other.id))
        assertEquals(listOf("plugins.json"), files.listFiles()!!.map { it.name })
    }

    @Test
    fun `temp creation failure leaves memory and old persisted records unchanged`() {
        val original = plugin("selected", false)
        registry.publishInstalledPlugin(original.id) { original }
        val oldText = File(files, "plugins.json").readText()
        val savedFiles = File(temp.root, "saved-files")
        // 保留真实旧文件，用同名普通文件阻断临时文件创建，避免依赖权限或磁盘容量。
        assertTrue(files.renameTo(savedFiles))
        files.writeText("blocked filesDir")

        assertFalse(registry.setPluginEnabled(original.id, true))

        assertEquals(original, registry.getPluginById(original.id))
        assertEquals(oldText, File(savedFiles, "plugins.json").readText())
        assertEquals(original, PluginRegistry(applicationFor(savedFiles)).getPluginById(original.id))
        assertEquals("blocked filesDir", files.readText())
    }

    @Test
    fun `replacement failure leaves memory and old persisted records unchanged`() {
        val original = plugin("selected", true)
        registry.publishInstalledPlugin(original.id) { original }
        val target = File(files, "plugins.json")
        val oldText = target.readText()
        val savedFiles = temp.newFolder("saved-files")
        val oldRecord = File(savedFiles, "plugins.json")
        assertTrue(target.renameTo(oldRecord))
        assertTrue(target.mkdir())
        val blocker = File(target, "occupied").apply { writeText("keep") }

        assertFalse(registry.setPluginEnabled(original.id, false))

        assertEquals(original, registry.getPluginById(original.id))
        assertEquals(oldText, oldRecord.readText())
        assertEquals(original, PluginRegistry(applicationFor(savedFiles)).getPluginById(original.id))
        assertEquals("keep", blocker.readText())
        assertEquals(listOf(target), files.listFiles()!!.toList())
    }

    @Test
    fun `unknown plugin returns false without creating a registry`() {
        assertFalse(registry.setPluginEnabled("missing", true))
        assertNull(registry.getPluginById("missing"))
        assertFalse(File(files, "plugins.json").exists())
    }

    @Test
    fun `unchanged state succeeds without replacing the persisted snapshot`() {
        val original = plugin("selected", false)
        registry.publishInstalledPlugin(original.id) { original }
        val target = File(files, "plugins.json")
        val before = target.readText()

        assertTrue(registry.setPluginEnabled(original.id, false))

        assertEquals(original, registry.getPluginById(original.id))
        assertEquals(before, target.readText())
    }

    private fun applicationFor(directory: File): Application = object : Application() {
        override fun getFilesDir(): File = directory
    }

    private fun plugin(id: String, enabled: Boolean) = PluginInfo(
        id = id, name = "Plugin $id", iconResId = 0, versionCode = 0,
        versionName = "1.2.3", path = File(files, "plugins/$id/main.js").absolutePath,
        description = "Keep metadata", type = "tool", enabled = enabled,
        installTime = 123L, source = PluginSource.FILE, trustLevel = TrustLevel.THIRD_PARTY,
        entryScript = "main.js", declaredHosts = listOf("example.com"), allowCustomHosts = true,
    )
}

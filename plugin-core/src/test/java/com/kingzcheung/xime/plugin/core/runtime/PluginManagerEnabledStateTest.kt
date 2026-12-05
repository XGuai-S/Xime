package com.kingzcheung.xime.plugin.core.runtime

import android.app.Application
import com.kingzcheung.xime.plugin.core.api.IPluginEntryClass
import com.kingzcheung.xime.plugin.core.model.PluginContext
import com.kingzcheung.xime.plugin.core.model.PluginFrameworkContext
import com.kingzcheung.xime.plugin.core.model.PluginInfo
import com.kingzcheung.xime.plugin.core.runtime.installer.PluginRegistry
import com.kingzcheung.xime.plugin.core.runtime.loader.LoadedPluginInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PluginManagerEnabledStateTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val contextField = PluginManager::class.java.getDeclaredField("frameworkContext").apply {
        isAccessible = true
    }
    private var previousContext: Any? = null
    private lateinit var previousLoaded: Map<String, LoadedPluginInfo>
    private lateinit var previousInstances: Map<String, IPluginEntryClass>
    private lateinit var files: File
    private lateinit var application: Application
    private lateinit var context: PluginFrameworkContext
    private var unloadCalls = 0
    private var enabledAtUnload: Boolean? = null

    @Before
    fun setUp() {
        files = temp.newFolder("files")
        application = object : Application() {
            override fun getFilesDir(): File = files
        }
        context = PluginFrameworkContext(application)
        context.initializeLifecycleManager()
        previousContext = contextField.get(PluginManager)
        previousLoaded = PluginManager.loadedPluginsFlow.value
        previousInstances = PluginManager.pluginInstancesFlow.value
        contextField.set(PluginManager, context)
    }

    @After
    fun tearDown() {
        contextField.set(PluginManager, previousContext)
        (PluginManager.loadedPluginsFlow as MutableStateFlow<Map<String, LoadedPluginInfo>>).value = previousLoaded
        (PluginManager.pluginInstancesFlow as MutableStateFlow<Map<String, IPluginEntryClass>>).value = previousInstances
    }

    @Test
    fun `successful disable persists before unloading the live instance`() = runBlocking {
        val original = seed(enabled = true, loaded = true)

        assertTrue(PluginManager.setPluginEnabled(original.id, false))

        assertEquals(false, context.pluginRegistry.getPluginById(original.id)?.enabled)
        assertEquals(false, PluginRegistry(application).getPluginById(original.id)?.enabled)
        assertEquals("onUnload must observe an already committed disabled state", false, enabledAtUnload)
        assertEquals(1, unloadCalls)
        assertTrue(context.loadedPlugins.isEmpty())
        assertTrue(context.pluginInstances.isEmpty())
        assertTrue(PluginManager.loadedPluginsFlow.value.isEmpty())
        assertTrue(PluginManager.pluginInstancesFlow.value.isEmpty())
    }

    @Test
    fun `failed disable returns false and preserves the live instance and flows`() = runBlocking {
        val original = seed(enabled = true, loaded = true)
        val instance = context.pluginInstances.getValue(original.id)
        val loaded = context.loadedPlugins.getValue(original.id)
        val beforeLoadedFlow = PluginManager.loadedPluginsFlow.value
        val beforeInstancesFlow = PluginManager.pluginInstancesFlow.value
        val target = File(files, "plugins.json")
        val oldText = target.readText()
        val savedFiles = temp.newFolder("saved-files")
        val saved = File(savedFiles, "plugins.json")
        assertTrue(target.renameTo(saved))
        assertTrue(target.mkdir())
        File(target, "occupied").writeText("keep")

        assertFalse(PluginManager.setPluginEnabled(original.id, false))

        assertEquals(original, context.pluginRegistry.getPluginById(original.id))
        assertSame(instance, context.pluginInstances[original.id])
        assertSame(loaded, context.loadedPlugins[original.id])
        assertSame(beforeLoadedFlow, PluginManager.loadedPluginsFlow.value)
        assertSame(beforeInstancesFlow, PluginManager.pluginInstancesFlow.value)
        assertEquals(0, unloadCalls)
        assertEquals(oldText, saved.readText())
        val savedApplication = object : Application() {
            override fun getFilesDir(): File = savedFiles
        }
        assertEquals(true, PluginRegistry(savedApplication).getPluginById(original.id)?.enabled)
    }

    @Test
    fun `failed enable returns false without publishing enabled memory or starting runtime`() = runBlocking {
        val original = seed(enabled = false, loaded = false)
        val target = File(files, "plugins.json")
        val saved = File(temp.root, "old-plugins.json")
        val oldText = target.readText()
        assertTrue(target.renameTo(saved))
        assertTrue(target.mkdir())
        File(target, "occupied").writeText("keep")

        assertFalse(PluginManager.setPluginEnabled(original.id, true))

        assertEquals(original, context.pluginRegistry.getPluginById(original.id))
        assertEquals(oldText, saved.readText())
        assertTrue(context.loadedPlugins.isEmpty())
        assertTrue(context.pluginInstances.isEmpty())
        assertEquals(0, unloadCalls)
    }

    @Test
    fun `successful enable persists without implicitly launching a runtime`() = runBlocking {
        val original = seed(enabled = false, loaded = false)

        assertTrue(PluginManager.setPluginEnabled(original.id, true))

        assertEquals(true, context.pluginRegistry.getPluginById(original.id)?.enabled)
        assertEquals(true, PluginRegistry(application).getPluginById(original.id)?.enabled)
        assertTrue(context.loadedPlugins.isEmpty())
        assertTrue(context.pluginInstances.isEmpty())
    }

    @Test
    fun `unknown plugin fails and repeated state retains the existing no-op behavior`() = runBlocking {
        val original = seed(enabled = true, loaded = true)
        val before = File(files, "plugins.json").readText()
        val instance = context.pluginInstances[original.id]

        assertFalse(PluginManager.setPluginEnabled("missing", false))
        assertTrue(PluginManager.setPluginEnabled(original.id, true))

        assertEquals(before, File(files, "plugins.json").readText())
        assertSame(instance, context.pluginInstances[original.id])
        assertEquals(0, unloadCalls)
    }

    private fun seed(enabled: Boolean, loaded: Boolean): PluginInfo {
        val plugin = PluginInfo(
            id = "enabled.test", name = "Test", iconResId = 0, versionCode = 0,
            versionName = "1.0.0", path = File(files, "main.js").absolutePath,
            description = "Enabled state test", enabled = enabled,
        )
        context.pluginRegistry.publishInstalledPlugin(plugin.id) { plugin }
        if (loaded) {
            context.loadedPlugins[plugin.id] = LoadedPluginInfo(plugin)
            context.pluginInstances[plugin.id] = object : IPluginEntryClass {
                override fun onLoad(context: PluginContext) = Unit
                override fun onUnload() {
                    unloadCalls++
                    enabledAtUnload = PluginRegistry(application).getPluginById(plugin.id)?.enabled
                }
            }
        }
        return plugin
    }
}

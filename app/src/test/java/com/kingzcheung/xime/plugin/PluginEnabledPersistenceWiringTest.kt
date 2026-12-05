package com.kingzcheung.xime.plugin

import com.kingzcheung.xime.RepoFiles
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginEnabledPersistenceWiringTest {
    @Test
    fun `plugin settings stops before preferences and runtime when persistence fails`() {
        val source = RepoFiles.file("src/main/java/com/kingzcheung/xime/viewmodel/PluginsSettingsViewModel.kt").readText()
        val body = source.substringAfter("fun setPluginEnabled(pluginId: String, enabled: Boolean)")
            .substringBefore("\n    fun uninstallPlugin(")
        val guard = "if (!PluginManager.setPluginEnabled(pluginId, enabled)) return@withContext false"
        val guardIndex = body.indexOf(guard)
        val prefsIndex = body.indexOf("SettingsPreferences.setPluginEnabled(context, pluginId, enabled)")
        val launchIndex = body.indexOf("PluginManager.launchPlugin(pluginId)")
        assertTrue("must return before changing preferences or starting runtime", guardIndex >= 0)
        assertTrue("preferences must follow successful persistence", prefsIndex > guardIndex)
        assertTrue("runtime start must follow successful persistence", launchIndex > prefsIndex)
        assertFalse("the manager owns disable unloading", "PluginManager.unloadPlugin(pluginId)" in body)

        val failure = body.substringAfter("if (!saved) {").substringBefore("return@launch")
        assertTrue("persistence false must reach the existing UI error channel", "errorMsg = \"保存插件启停状态失败，请重试\"" in failure)
        assertFalse("failure must preserve preference flags", "SettingsPreferences.setPluginEnabled" in failure)
        assertFalse("failure must preserve list state", "extensions =" in failure)
        assertTrue("successful persistence must update the UI snapshot", body.indexOf("extensions = state.extensions.map") > body.indexOf("return@launch"))
    }

    @Test
    fun `crash recovery waits for disable and stays on the page when it fails`() {
        val source = RepoFiles.file("plugin-core/src/main/java/com/kingzcheung/xime/plugin/core/security/crash/CrashActivity.kt").readText()
        val body = source.substringAfter("private fun handleRestartApp(disablePlugin: Boolean)")
            .substringBefore("\n    private fun createDefaultCrashInfo(")
        assertTrue("restart must use the activity lifecycle", "lifecycleScope.launch" in body)
        assertTrue("disable must finish before the navigation decision", "val disabled = withContext(Dispatchers.IO)" in body)
        assertTrue("explicit restart without disable remains supported", "if (disablePlugin && pluginId != null)" in body)
        val disableIndex = body.indexOf("PluginManager.setPluginEnabled(pluginId, false)")
        val failureIndex = body.indexOf("if (!disabled) {")
        val returnIndex = body.indexOf("return@launch", failureIndex)
        assertTrue(disableIndex >= 0 && failureIndex > disableIndex && returnIndex > failureIndex)
        val failure = body.substring(failureIndex, returnIndex)
        assertTrue("failure must show feedback", "Toast.makeText" in failure)
        assertFalse("failure must retain the current page", "finishAffinity()" in failure)
        assertFalse("failure must not launch a replacement activity", "startActivity(" in failure)
        assertTrue("navigation must follow the failure return", body.indexOf("startActivity(it)") > returnIndex)
        assertTrue("closing the crash page must follow the failure return", body.indexOf("finishAffinity()") > returnIndex)
    }

    @Test
    fun `backup and speech callers retain their existing persistence failure guards`() {
        val backup = RepoFiles.file("src/main/java/com/kingzcheung/xime/ui/settings/BackupSettingsScreen.kt").readText()
        val activation = backup.substringAfter("setEnabled = { id, enabled ->").substringBefore("launch = { id ->")
        assertTrue("backup preferences must only follow a successful save", "if (saved) SettingsPreferences.setPluginEnabled(context, id, enabled)" in activation)
        assertTrue("backup activation must receive the false result", Regex("saved\\s*}").containsMatchIn(activation))
        assertTrue("rollback must also check persistence", "check(PluginManager.setPluginEnabled(plugin.id, plugin.enabled))" in backup)

        val speech = RepoFiles.file("src/main/java/com/kingzcheung/xime/ui/settings/SpeechToTextSettingsScreen.kt").readText()
        val selection = speech.substringAfter("onProviderSelect = { provider ->").substringBefore("onManagePlugins =")
        val guardIndex = selection.indexOf("if (!PluginManager.setPluginEnabled(provider.id, true)) return@launch")
        assertTrue("speech selection must stop on persistence failure", guardIndex >= 0)
        assertTrue(selection.indexOf("SettingsPreferences.setSttOnlinePluginId(context, provider.id)") > guardIndex)
        assertTrue(selection.indexOf("SettingsPreferences.setPluginEnabled(context, provider.id, true)") > guardIndex)
        assertTrue(selection.indexOf("PluginManager.launchPlugin(provider.id)") > guardIndex)
    }
}

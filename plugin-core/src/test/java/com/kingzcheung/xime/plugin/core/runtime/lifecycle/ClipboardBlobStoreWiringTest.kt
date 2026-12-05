package com.kingzcheung.xime.plugin.core.runtime.lifecycle

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ClipboardBlobStoreWiringTest {
    @Test fun `clipboard and backup adapters share the host blob factory`() {
        var root: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        var source: File? = null
        while (root != null && source == null) {
            File(root, "plugin-core/src/main/java/com/kingzcheung/xime/plugin/core/runtime/lifecycle/PluginLifecycleManager.kt")
                .takeIf { it.isFile }?.let { source = it }
            root = root.parentFile
        }
        val code = source!!.readText()
        for (category in listOf("CLIPBOARD_SYNC", "BACKUP")) {
            val branch = code.substringAfter("PluginCategory.$category ->").substringBefore("PluginCategory.")
            assertTrue(category, branch.contains("blobStore = PluginManager.blobStoreFactory?.invoke(plugin.id)"))
        }
    }
}

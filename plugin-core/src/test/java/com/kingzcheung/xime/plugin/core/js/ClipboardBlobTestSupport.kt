package com.kingzcheung.xime.plugin.core.js

import com.kingzcheung.xime.plugin.core.js.http.BlobStore
import java.io.File

/** 剪贴板下载测试使用真实临时文件，记录逐句柄释放而非全局清理。 */
internal class ClipboardBlobTestStore(private val root: File) : BlobStore {
    private data class Entry(val owner: String, val file: File)
    private val entries = mutableMapOf<String, Entry>()
    val releaseCalls = mutableListOf<String>()
    val resolveOwners = mutableListOf<String>()
    var releaseAllCalls = 0
    var failRelease = false
    var nextFile: File? = null

    override fun createTempFile(ownerPluginId: String): File = File.createTempFile("clipboard-", ".blob", root)

    override fun register(ownerPluginId: String, file: File, owned: Boolean): String {
        val id = "clipboard-${entries.size}-${file.name}"
        entries[id] = Entry(ownerPluginId, file)
        return id
    }

    fun put(owner: String, bytes: ByteArray): String {
        val file = createTempFile(owner).apply { writeBytes(bytes) }
        return register(owner, file, owned = true)
    }

    fun contains(id: String): Boolean = id in entries

    override fun resolve(pluginId: String, id: String): File? {
        resolveOwners += pluginId
        return entries[id]?.takeIf { it.owner == pluginId }?.let { nextFile ?: it.file }
    }

    override fun release(id: String) {
        releaseCalls += id
        if (failRelease) error("release failed")
        entries.remove(id)?.file?.delete()
    }

    override fun releaseAll(ownerPluginId: String): Int {
        releaseAllCalls++
        error("pull 不得全局回收句柄")
    }
}

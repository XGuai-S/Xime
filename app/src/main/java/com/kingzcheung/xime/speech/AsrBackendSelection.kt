package com.kingzcheung.xime.speech

/** 已发布 ASR 后端所对应的用户选择快照。 */
internal object AsrBackendSelection {
    fun key(useLocal: Boolean, onlinePluginId: String, localModelId: String?): String =
        if (useLocal) "local:${localModelId.orEmpty()}" else "online:$onlinePluginId"

    fun isStale(publishedKey: String?, currentKey: String): Boolean =
        publishedKey != null && publishedKey != currentKey
}

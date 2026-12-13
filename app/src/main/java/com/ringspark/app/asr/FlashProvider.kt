package com.ringspark.app.asr

internal enum class AsrPrefer(val pref: String) {
    CLOUD_FIRST("cloud_first"),
    ON_DEVICE_FIRST("on_device_first");

    companion object {
        fun fromStored(prefer: String?, legacyProvider: String?): AsrPrefer {
            entries.firstOrNull { it.pref == prefer }?.let { return it }
            return if (legacyProvider == "on_device") ON_DEVICE_FIRST else CLOUD_FIRST
        }
    }
}

internal enum class AsrRoute { CLOUD, LOCAL, SETUP }

internal fun resolveAsrRoute(prefer: AsrPrefer, cloudReady: Boolean, localReady: Boolean): AsrRoute {
    if (prefer == AsrPrefer.ON_DEVICE_FIRST && localReady) return AsrRoute.LOCAL
    if (cloudReady) return AsrRoute.CLOUD
    if (localReady) return AsrRoute.LOCAL
    return AsrRoute.SETUP
}

internal object FlashEndpoints {
    fun trim(url: String): String = url.trim().trimEnd('/')

    fun bailianRoot(url: String): String {
        var value = trim(url)
        value = value.removeSuffix("/compatible-mode/v1")
        value = value.removeSuffix("/api/v1")
        return value
    }

    fun bailianList(url: String) = "${bailianRoot(url)}/api/v1/models"

    fun bailianAsr(url: String) = "${bailianRoot(url)}/api/v1/services/aigc/multimodal-generation/generation"

    fun bailianChat(url: String) = "${bailianRoot(url)}/compatible-mode/v1/chat/completions"
}

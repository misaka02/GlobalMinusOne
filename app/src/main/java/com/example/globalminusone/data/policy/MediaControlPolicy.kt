package com.example.globalminusone.data.policy

internal object MediaControlPolicy

internal enum class MediaOutputRoute(val label: String) {
    BLUETOOTH("蓝牙音频"),
    USB("USB 音频"),
    WIRED("有线耳机"),
    SPEAKER("扬声器"),
    OTHER("外部音频")
}

// Mirrors android.media.AudioDeviceInfo constants cleanly for host JVM unit tests.
private const val AUDIO_DEV_SPEAKER = 2
private const val AUDIO_DEV_WIRED_HEADSET = 3
private const val AUDIO_DEV_WIRED_PHONES = 4
private const val AUDIO_DEV_BT_SCO = 7
private const val AUDIO_DEV_BT_A2DP = 8
private const val AUDIO_DEV_USB_DEVICE = 11
private const val AUDIO_DEV_USB_HEADSET = 22
private const val AUDIO_DEV_BLE_HEADSET = 26
private const val AUDIO_DEV_BLE_SPEAKER = 27

internal fun resolvePrimaryMediaOutputRoute(outputDeviceTypes: Collection<Int>): MediaOutputRoute {
    if (outputDeviceTypes.isEmpty()) return MediaOutputRoute.SPEAKER
    return when {
        outputDeviceTypes.any {
            it == AUDIO_DEV_BT_A2DP || it == AUDIO_DEV_BLE_HEADSET || it == AUDIO_DEV_BLE_SPEAKER || it == AUDIO_DEV_BT_SCO
        } -> MediaOutputRoute.BLUETOOTH
        outputDeviceTypes.any { it == AUDIO_DEV_USB_HEADSET || it == AUDIO_DEV_USB_DEVICE } -> MediaOutputRoute.USB
        outputDeviceTypes.any { it == AUDIO_DEV_WIRED_HEADSET || it == AUDIO_DEV_WIRED_PHONES } -> MediaOutputRoute.WIRED
        outputDeviceTypes.any { it == AUDIO_DEV_SPEAKER } -> MediaOutputRoute.SPEAKER
        else -> MediaOutputRoute.OTHER
    }
}

internal fun formatMediaPlaybackStatus(
    isMusicActive: Boolean,
    volumePercent: Int,
    route: MediaOutputRoute
): String {
    val stateLabel = if (isMusicActive) "播放中" else "已暂停"
    return "$stateLabel · ${route.label} · 音量 ${volumePercent.coerceIn(0, 100)}%"
}

package org.openxtend.model

enum class ConnectionStatus {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    CONNECTED
}

enum class NotificationApp(val typeId: Int, val title: String) {
    SMS(1, "SMS"),
    EMAIL(2, "Email"),
    WECHAT(3, "WeChat"),
    SNAPCHAT(4, "Snapchat"),
    FACEBOOK(6, "Facebook"),
    TWITTER(7, "X (Twitter)"),
    WHATSAPP(8, "WhatsApp"),
    MESSENGER(9, "Messenger"),
    INSTAGRAM(10, "Instagram"),
    LINKEDIN(11, "LinkedIn"),
    CALENDAR(12, "Calendar"),
    SKYPE(13, "Skype"),
    TELEGRAM(0x17, "Telegram"),
    GENERIC(0x18, "Notification")
}

data class WatchInfo(
    val deviceName: String = "boAt Xtend",
    val deviceAddress: String = "",
    val deviceId: Int = 0,
    val firmwareVersion: Int = 0,
    val batteryPercent: Int = 0,
    val batteryMv: Int = 0,
    val isCharging: Boolean = false,
    val isLowPower: Boolean = false,
    val isPaired: Boolean = false,
    val liveSteps: Int = 0,
    val liveHeartRate: Int = 0,
    val liveCalories: Int = 0,
    val liveDistanceMeters: Int = 0,
    val liveSpo2: Int = 0,
    val liveStress: Int = 0,
    val sleepMinutes: Int = 0,
    val lastSyncEpoch: Long = 0L,
    val lastHealthSyncEpoch: Long = 0L,
    val lastHrUpdatedEpoch: Long = 0L,
    val lastSpo2UpdatedEpoch: Long = 0L,
    val lastStressUpdatedEpoch: Long = 0L,
    val lastSleepUpdatedEpoch: Long = 0L,
    val lastSyncStatus: String = "",
    val lastWeatherSummary: String = "",
    val lastWeatherTempC: Int? = null
)

data class WatchSettings(
    val raiseToWake: Boolean = true,
    val musicControl: Boolean = true,
    val weatherEnabled: Boolean = true,
    val doNotDisturb: Boolean = false,
    val dndStartHour: Int = 22,
    val dndEndHour: Int = 7,
    val sedentaryEnabled: Boolean = false,
    val sedentaryIntervalMin: Int = 60,
    val drinkWaterEnabled: Boolean = false,
    val drinkWaterIntervalMin: Int = 90,
    val continuousHr: Boolean = true,
    val continuousSpo2: Boolean = false,
    val stressMonitoring: Boolean = false,
    val stepGoal: Int = 8000,
    val brightnessPercent: Int = 80,
    val screenTimeoutSec: Int = 10,
    val is24Hour: Boolean = true,
    val isMetric: Boolean = true,
    val isLeftWrist: Boolean = true,
    val antiLostEnabled: Boolean = false,
    val cameraModeEnabled: Boolean = false,
    val enabledNotificationApps: Set<NotificationApp> = NotificationApp.values().toSet()
)

enum class AudioStreamState {
    IDLE,
    RECORDING,
    COMPLETE
}

enum class AudioDecodeMode(val label: String) {
    MSBC("mSBC"),
    PCM_16_LE("PCM16 LE"),
    PCM_16_BE("PCM16 BE"),
    PCM_8_UNSIGNED("PCM8"),
    IMA_ADPCM("ADPCM")
}

enum class AudioPacketSource(val tag: String) {
    BULK("BULK"),
    NORMAL("NORM"),
    CONTROL("CTRL")
}

data class AudioPacketLogEntry(
    val timestampMs: Long,
    val elapsedMs: Long,
    val source: AudioPacketSource,
    val length: Int,
    val hexPreview: String
)

data class VoiceQaEntry(
    val timestampMs: Long,
    val replyText: String,
    val source: String = ""
)

data class WatchAudioDebugState(
    val streamState: AudioStreamState = AudioStreamState.IDLE,
    val isManualCapture: Boolean = false,
    val bulkPacketCount: Int = 0,
    val bulkByteCount: Int = 0,
    val normalPacketCount: Int = 0,
    val normalByteCount: Int = 0,
    val idleBulkPacketCount: Int = 0,
    val totalCapturedBytes: Int = 0,
    val captureDurationMs: Long = 0L,
    val liveLevel: Float = 0f,
    val formatHint: String = "No audio captured yet",
    val liveMonitorEnabled: Boolean = true,
    val debugOnlyMode: Boolean = false,
    val speakReplyEnabled: Boolean = false,
    val nativeAlexaReplyEnabled: Boolean = true,
    val mirrorReplyToWatch: Boolean = false,
    val isPlayingBack: Boolean = false,
    val sampleRate: Int = 16000,
    val decodeMode: AudioDecodeMode = AudioDecodeMode.MSBC,
    val headerSkipPerPacket: Int = 0,
    val lastStatusNote: String = "",
    val lastGeminiReply: String = "",
    val voiceHistory: List<VoiceQaEntry> = emptyList(),
    val recentPackets: List<AudioPacketLogEntry> = emptyList()
)


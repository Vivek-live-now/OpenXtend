package org.openxtend.ai

import org.openxtend.model.WatchInfo
import org.openxtend.util.AudioUtils
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure-Kotlin helpers to maximize Google Gemini API free-tier longevity on OpenXtend:
 * - Prefer Flash-Lite models first (much higher free RPD than Flash).
 * - Cooldown dead (404) or rate-limited (429) models instead of burning retries.
 * - Skip too-short or silent watch mic captures before calling Gemini.
 * - Answer simple time/date/watch-telemetry text queries locally (0 API calls).
 */
object GeminiQuotaSaver {

    enum class AudioSkipReason(val label: String) {
        TOO_SHORT("too short"),
        SILENT("silent")
    }

    /**
     * Ordered with Flash-Lite models FIRST so the ~20 RPD Flash pool is preserved as fallback.
     * Dead (404) or exhausted (429) models are automatically put on cooldown per device.
     */
    val MODEL_CANDIDATES: List<String> = listOf(
        "gemini-flash-lite-latest",
        "gemini-3.5-flash-lite",
        "gemini-2.5-flash-lite",
        "gemini-3.5-flash",
        "gemini-2.5-flash",
        "gemini-flash-latest",
        "gemini-2.0-flash"
    )

    /**
     * Ordered for Google Search Grounding (`{"google_search": {}}`), which is reliably supported
     * on Flash models first (some Flash-Lite builds reject or rate-limit `google_search`).
     */
    val SEARCH_MODEL_CANDIDATES: List<String> = listOf(
        "gemini-2.5-flash",
        "gemini-3.5-flash",
        "gemini-flash-latest",
        "gemini-2.0-flash",
        "gemini-3.5-flash-lite",
        "gemini-2.5-flash-lite",
        "gemini-flash-lite-latest"
    )

    const val MIN_AUDIO_DURATION_MS = 400L
    const val MIN_AUDIO_PEAK_AMPLITUDE = 120

    private val COOLDOWN_NOT_FOUND_MS = 24L * 60 * 60 * 1000 // 24 hours
    private val COOLDOWN_DAILY_QUOTA_MS = 2L * 60 * 60 * 1000 // 2 hours
    private val COOLDOWN_RATE_LIMIT_MS = 60L * 1000 // 60 seconds
    private val COOLDOWN_SERVER_ERROR_MS = 30L * 1000 // 30 seconds

    private val NON_CACHEABLE_REGEX = Regex(
        """\b(time|date|today|tomorrow|yesterday|now|weather|battery|step|steps|heart|pulse|bpm|spo2|oxygen|stress|sleep|calorie|calories)\b"""
    )

    private val RETRY_DELAY_REGEX = Regex(""""retryDelay"\s*:\s*"(\d+(?:\.\d+)?)s"""")

    /**
     * Returns true when retrying another model with the same API key cannot succeed.
     */
    fun isNonRetryableAuthError(httpCode: Int): Boolean {
        return httpCode == 401 || httpCode == 403
    }

    /**
     * Compute how long to skip a model after an unsuccessful HTTP response.
     */
    fun extractRetryCooldownMs(httpCode: Int, errorBody: String): Long {
        if (httpCode == 404) return COOLDOWN_NOT_FOUND_MS
        if (httpCode == 429) {
            RETRY_DELAY_REGEX.find(errorBody)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { secs ->
                val parsedMs = (secs * 1000.0).toLong().coerceIn(15_000L, COOLDOWN_DAILY_QUOTA_MS)
                if (parsedMs > 0L) return parsedMs
            }
            val lower = errorBody.lowercase(Locale.US)
            return if (lower.contains("perday") || lower.contains("per day") || lower.contains("daily")) {
                COOLDOWN_DAILY_QUOTA_MS
            } else {
                COOLDOWN_RATE_LIMIT_MS
            }
        }
        if (httpCode in 500..599) return COOLDOWN_SERVER_ERROR_MS
        return 0L
    }

    /**
     * Prevent accidental brief taps or silent clips from burning Gemini RPD calls.
     */
    fun shouldSkipAudio(
        pcm16Le: ByteArray,
        sampleRate: Int,
        minDurationMs: Long = MIN_AUDIO_DURATION_MS,
        minPeak: Int = MIN_AUDIO_PEAK_AMPLITUDE
    ): AudioSkipReason? {
        if (sampleRate <= 0 || pcm16Le.size < 2) return AudioSkipReason.TOO_SHORT
        val durationMs = (pcm16Le.size / 2L) * 1000L / sampleRate.toLong()
        if (durationMs < minDurationMs) return AudioSkipReason.TOO_SHORT
        if (AudioUtils.computePeakPcm16Le(pcm16Le) < minPeak) return AudioSkipReason.SILENT
        return null
    }

    /**
     * Returns whether a text prompt is safe to cache briefly without going stale.
     */
    fun isCacheablePrompt(prompt: String): Boolean {
        val lower = prompt.trim().lowercase(Locale.US)
        if (lower.isEmpty()) return false
        return !NON_CACHEABLE_REGEX.containsMatchIn(lower)
    }

    /**
     * Normalize prompt string for cache lookup.
     */
    fun normalizePromptKey(prompt: String): String {
        return prompt.trim().lowercase(Locale.US).replace(Regex("\\s+"), " ")
    }

    /**
     * Answer simple wrist questions directly on-device with 0 Gemini API calls.
     * Matches short, unambiguous queries only so open-ended questions still reach Gemini.
     */
    fun tryAnswerLocally(
        prompt: String,
        watchInfo: WatchInfo? = null,
        nowEpochMs: Long = System.currentTimeMillis()
    ): String? {
        val q = normalizePromptKey(prompt).trimEnd('?', '.', '!')
        if (q.isEmpty() || q.length > 48) return null

        return when {
            q in setOf("what time is it", "what time it is", "time", "current time", "tell me the time", "what is the time") -> {
                val timeStr = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(nowEpochMs))
                "It is $timeStr."
            }
            q in setOf("what is the date", "what is the date today", "what date is it", "date", "today date", "todays date", "today's date", "what day is it", "what day is today") -> {
                val dateStr = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(Date(nowEpochMs))
                "Today is $dateStr."
            }
            watchInfo != null && q in setOf("battery", "watch battery", "battery level", "what is my battery", "how much battery") -> {
                if (watchInfo.batteryPercent > 0) {
                    val suffix = if (watchInfo.isCharging) " (charging)" else ""
                    "Watch battery is ${watchInfo.batteryPercent}%$suffix."
                } else null
            }
            watchInfo != null && q in setOf("steps", "my steps", "step count", "how many steps", "steps today") -> {
                "Steps today: ${watchInfo.liveSteps}."
            }
            watchInfo != null && q in setOf("calories", "my calories", "calories burned") -> {
                val active = org.openxtend.data.estimateActiveCalories(watchInfo.liveSteps)
                if (watchInfo.liveCalories > active) {
                    "Active: $active kcal (watch total incl. BMR: ${watchInfo.liveCalories})."
                } else {
                    "Active calories: $active kcal."
                }
            }
            watchInfo != null && q in setOf("heart rate", "my heart rate", "pulse", "bpm") -> {
                if (watchInfo.liveHeartRate > 0) "Heart rate: ${watchInfo.liveHeartRate} BPM." else null
            }
            watchInfo != null && q in setOf("spo2", "oxygen", "blood oxygen") -> {
                if (watchInfo.liveSpo2 > 0) "SpO2: ${watchInfo.liveSpo2}%." else null
            }
            watchInfo != null && q in setOf("weather", "current weather", "whats the weather", "what's the weather", "what is the weather") -> {
                watchInfo.lastWeatherSummary.takeIf { it.isNotBlank() }?.let { "Weather: $it." }
            }
            else -> null
        }
    }

    private val BRIGHTNESS_REGEX = Regex("""\b(?:set\s+)?brightness\s+(?:to\s+)?(\d{1,3})\s*%?""")
    private val SEARCH_QUERY_REGEX = Regex(
        """\b(news|score|scores|live|latest|current price|stock|bitcoin|btc|match|who won|release date|forecast|breaking|trending)\b"""
    )

    fun looksLikeLiveWebQuery(prompt: String): Boolean {
        return SEARCH_QUERY_REGEX.containsMatchIn(prompt.lowercase(Locale.US))
    }

    /**
     * Zero-API-call offline fast-path for unambiguous short commands.
     */
    fun tryMatchFastAction(prompt: String): WatchVoiceAction? {
        val q = normalizePromptKey(prompt).trimEnd('?', '.', '!')
        if (q.isEmpty() || q.length > 52) return null

        BRIGHTNESS_REGEX.find(q)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { pct ->
            return WatchVoiceAction.SetBrightness(pct.coerceIn(10, 100))
        }

        return when (q) {
            "turn on dnd", "dnd on", "enable dnd", "do not disturb on" ->
                WatchVoiceAction.ToggleSetting(WatchVoiceSetting.DND, true)
            "turn off dnd", "dnd off", "disable dnd", "do not disturb off" ->
                WatchVoiceAction.ToggleSetting(WatchVoiceSetting.DND, false)
            "enable raise to wake", "raise to wake on", "turn on raise to wake" ->
                WatchVoiceAction.ToggleSetting(WatchVoiceSetting.RAISE_TO_WAKE, true)
            "disable raise to wake", "raise to wake off", "turn off raise to wake" ->
                WatchVoiceAction.ToggleSetting(WatchVoiceSetting.RAISE_TO_WAKE, false)
            "dim screen", "dim watch", "low brightness" ->
                WatchVoiceAction.SetBrightness(20)
            "max brightness", "full brightness", "bright screen" ->
                WatchVoiceAction.SetBrightness(100)
            "ring my phone", "find my phone", "find phone" ->
                WatchVoiceAction.FindPhone
            "find my watch", "find watch", "buzz my watch" ->
                WatchVoiceAction.FindWatch
            "sync watch", "sync my watch" ->
                WatchVoiceAction.SyncWatch
            "pause", "pause music", "stop music" ->
                WatchVoiceAction.ControlPhoneMedia(PhoneMediaCommand.PAUSE)
            "play", "play music", "resume music" ->
                WatchVoiceAction.ControlPhoneMedia(PhoneMediaCommand.PLAY)
            "next song", "skip song", "next track", "skip" ->
                WatchVoiceAction.ControlPhoneMedia(PhoneMediaCommand.NEXT)
            "previous song", "prev song", "previous track" ->
                WatchVoiceAction.ControlPhoneMedia(PhoneMediaCommand.PREVIOUS)
            "volume up", "louder" ->
                WatchVoiceAction.ControlPhoneMedia(PhoneMediaCommand.VOLUME_UP)
            "volume down", "quieter" ->
                WatchVoiceAction.ControlPhoneMedia(PhoneMediaCommand.VOLUME_DOWN)
            "mute", "mute phone" ->
                WatchVoiceAction.ControlPhoneMedia(PhoneMediaCommand.MUTE)
            "flashlight on", "torch on", "turn on flashlight", "turn on torch" ->
                WatchVoiceAction.SetFlashlight(true)
            "flashlight off", "torch off", "turn off flashlight", "turn off torch" ->
                WatchVoiceAction.SetFlashlight(false)
            "phone battery", "my phone battery" ->
                WatchVoiceAction.GetPhoneBattery
            "any messages", "notifications", "recent notifications", "check messages", "unread messages" ->
                WatchVoiceAction.GetNotifications(5)
            "my notes", "list notes", "show notes", "read my notes" ->
                WatchVoiceAction.ListNotes()
            "sleep mode", "good night", "good night mode", "night mode", "bedtime mode" ->
                WatchVoiceAction.ActivateMode("Sleep")
            "focus mode", "study mode", "work mode" ->
                WatchVoiceAction.ActivateMode("Focus")
            "gym mode", "workout mode" ->
                WatchVoiceAction.ActivateMode("Gym")
            "morning mode", "good morning mode" ->
                WatchVoiceAction.ActivateMode("Morning")
            "silent mode", "phone silent", "silence phone" ->
                WatchVoiceAction.SetRingerMode(PhoneRingerMode.SILENT)
            "vibrate mode", "phone vibrate", "set vibrate" ->
                WatchVoiceAction.SetRingerMode(PhoneRingerMode.VIBRATE)
            "ring mode", "normal mode", "unmute phone" ->
                WatchVoiceAction.SetRingerMode(PhoneRingerMode.NORMAL)
            "wifi settings", "open wifi", "wi-fi settings" ->
                WatchVoiceAction.OpenSystemPanel(SystemPanelTarget.WIFI)
            "bluetooth settings", "open bluetooth" ->
                WatchVoiceAction.OpenSystemPanel(SystemPanelTarget.BLUETOOTH)
            "hotspot settings", "open hotspot" ->
                WatchVoiceAction.OpenSystemPanel(SystemPanelTarget.HOTSPOT)
            "display settings", "brightness settings" ->
                WatchVoiceAction.OpenSystemPanel(SystemPanelTarget.DISPLAY)
            "sound settings", "volume settings" ->
                WatchVoiceAction.OpenSystemPanel(SystemPanelTarget.SOUND)
            "battery settings" ->
                WatchVoiceAction.OpenSystemPanel(SystemPanelTarget.BATTERY)
            "calendar", "my calendar", "upcoming events", "my schedule" ->
                WatchVoiceAction.GetCalendarEvents(2)
            "open whatsapp" -> WatchVoiceAction.OpenPhoneApp(PhoneAppTarget.WHATSAPP)
            "open telegram" -> WatchVoiceAction.OpenPhoneApp(PhoneAppTarget.TELEGRAM)
            "open instagram" -> WatchVoiceAction.OpenPhoneApp(PhoneAppTarget.INSTAGRAM)
            "open camera" -> WatchVoiceAction.OpenPhoneApp(PhoneAppTarget.CAMERA)
            "open maps" -> WatchVoiceAction.OpenPhoneApp(PhoneAppTarget.MAPS)
            "open chrome" -> WatchVoiceAction.OpenPhoneApp(PhoneAppTarget.CHROME)
            "open gmail" -> WatchVoiceAction.OpenPhoneApp(PhoneAppTarget.GMAIL)
            "open youtube" -> WatchVoiceAction.OpenPhoneApp(PhoneAppTarget.YOUTUBE)
            "open youtube music", "open yt music" -> WatchVoiceAction.OpenPhoneApp(PhoneAppTarget.YT_MUSIC)
            "open spotify" -> WatchVoiceAction.OpenPhoneApp(PhoneAppTarget.SPOTIFY)
            "open settings" -> WatchVoiceAction.OpenPhoneApp(PhoneAppTarget.SETTINGS)
            else -> null
        }
    }

    /**
     * Date bucket in America/Los_Angeles (matches Google AI Studio's midnight PT RPD reset).
     */
    fun ptDayKey(nowEpochMs: Long = System.currentTimeMillis()): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("America/Los_Angeles")
        return fmt.format(Date(nowEpochMs))
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append("%02x".format(b.toInt() and 0xFF))
        }
        return sb.toString()
    }
}

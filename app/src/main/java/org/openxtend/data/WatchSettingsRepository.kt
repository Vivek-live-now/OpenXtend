package org.openxtend.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persisted alarm definition stored independently of WatchModels.kt.
 */
data class StoredAlarm(
    val index: Int,
    val enabled: Boolean,
    val hour: Int,
    val minute: Int,
    val repeatMask: Int = 0x7F
)

/**
 * Snapshot of all persisted watch preferences.
 */
data class StoredWatchPreferences(
    val raiseToWake: Boolean = true,
    val musicControl: Boolean = true,
    val weatherEnabled: Boolean = true,
    val doNotDisturb: Boolean = false,
    val dndStartHour: Int = 22,
    val dndStartMin: Int = 0,
    val dndEndHour: Int = 7,
    val dndEndMin: Int = 0,
    val sedentaryEnabled: Boolean = false,
    val sedentaryIntervalMin: Int = 60,
    val drinkWaterEnabled: Boolean = false,
    val drinkWaterIntervalMin: Int = 60,
    val continuousHr: Boolean = true,
    val continuousSpo2: Boolean = false,
    val stressMonitoring: Boolean = false,
    val stepGoal: Int = 8000,
    val brightnessPercent: Int = 60,
    val screenTimeoutSec: Int = 10,
    val is24Hour: Boolean = false,
    val isMetric: Boolean = true,
    val isLeftWrist: Boolean = true,
    val antiLostEnabled: Boolean = false,
    val alarms: List<StoredAlarm> = emptyList(),
    val enabledNotificationAppNames: Set<String> = DEFAULT_NOTIFICATION_APPS
) {
    companion object {
        val DEFAULT_NOTIFICATION_APPS: Set<String> = setOf(
            "WHATSAPP",
            "SMS",
            "TELEGRAM"
        )
    }
}

/**
 * Entry recorded in the in-memory notification history ring buffer.
 */
data class NotificationHistoryEntry(
    val timestampMs: Long,
    val appName: String,
    val title: String,
    val text: String
)

/**
 * SharedPreferences-backed persistence layer for watch settings and alarms,
 * plus an in-memory notification history ring buffer shared between
 * NotificationCollectorService and NotificationsScreen.
 */
class WatchSettingsRepository(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    var raiseToWake: Boolean
        get() = prefs.getBoolean(KEY_RAISE_TO_WAKE, true)
        set(value) = prefs.edit().putBoolean(KEY_RAISE_TO_WAKE, value).apply()

    var musicControl: Boolean
        get() = prefs.getBoolean(KEY_MUSIC_CONTROL, true)
        set(value) = prefs.edit().putBoolean(KEY_MUSIC_CONTROL, value).apply()

    var weatherEnabled: Boolean
        get() = prefs.getBoolean(KEY_WEATHER_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_WEATHER_ENABLED, value).apply()

    var doNotDisturb: Boolean
        get() = prefs.getBoolean(KEY_DND_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_DND_ENABLED, value).apply()

    var dndStartHour: Int
        get() = prefs.getInt(KEY_DND_START_HOUR, 22).coerceIn(0, 23)
        set(value) = prefs.edit().putInt(KEY_DND_START_HOUR, value.coerceIn(0, 23)).apply()

    var dndStartMin: Int
        get() = prefs.getInt(KEY_DND_START_MIN, 0).coerceIn(0, 59)
        set(value) = prefs.edit().putInt(KEY_DND_START_MIN, value.coerceIn(0, 59)).apply()

    var dndEndHour: Int
        get() = prefs.getInt(KEY_DND_END_HOUR, 7).coerceIn(0, 23)
        set(value) = prefs.edit().putInt(KEY_DND_END_HOUR, value.coerceIn(0, 23)).apply()

    var dndEndMin: Int
        get() = prefs.getInt(KEY_DND_END_MIN, 0).coerceIn(0, 59)
        set(value) = prefs.edit().putInt(KEY_DND_END_MIN, value.coerceIn(0, 59)).apply()

    var sedentaryEnabled: Boolean
        get() = prefs.getBoolean(KEY_SEDENTARY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_SEDENTARY_ENABLED, value).apply()

    var sedentaryIntervalMin: Int
        get() = prefs.getInt(KEY_SEDENTARY_INTERVAL_MIN, 60).coerceIn(15, 180)
        set(value) = prefs.edit().putInt(KEY_SEDENTARY_INTERVAL_MIN, value.coerceIn(15, 180)).apply()

    var drinkWaterEnabled: Boolean
        get() = prefs.getBoolean(KEY_DRINK_WATER_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_DRINK_WATER_ENABLED, value).apply()

    var drinkWaterIntervalMin: Int
        get() = prefs.getInt(KEY_DRINK_WATER_INTERVAL_MIN, 60).coerceIn(15, 240)
        set(value) = prefs.edit().putInt(KEY_DRINK_WATER_INTERVAL_MIN, value.coerceIn(15, 240)).apply()

    var continuousHr: Boolean
        get() = prefs.getBoolean(KEY_CONTINUOUS_HR, true)
        set(value) = prefs.edit().putBoolean(KEY_CONTINUOUS_HR, value).apply()

    var continuousSpo2: Boolean
        get() = prefs.getBoolean(KEY_CONTINUOUS_SPO2, false)
        set(value) = prefs.edit().putBoolean(KEY_CONTINUOUS_SPO2, value).apply()

    var stressMonitoring: Boolean
        get() = prefs.getBoolean(KEY_STRESS_MONITORING, false)
        set(value) = prefs.edit().putBoolean(KEY_STRESS_MONITORING, value).apply()

    var stepGoal: Int
        get() = prefs.getInt(KEY_STEP_GOAL, 8000).coerceAtLeast(0)
        set(value) = prefs.edit().putInt(KEY_STEP_GOAL, value.coerceAtLeast(0)).apply()

    var brightnessPercent: Int
        get() = prefs.getInt(KEY_BRIGHTNESS_PERCENT, 60).coerceIn(10, 100)
        set(value) = prefs.edit().putInt(KEY_BRIGHTNESS_PERCENT, value.coerceIn(10, 100)).apply()

    var screenTimeoutSec: Int
        get() = prefs.getInt(KEY_SCREEN_TIMEOUT_SEC, 10).coerceIn(5, 30)
        set(value) = prefs.edit().putInt(KEY_SCREEN_TIMEOUT_SEC, value.coerceIn(5, 30)).apply()

    var is24Hour: Boolean
        get() = prefs.getBoolean(KEY_IS_24_HOUR, false)
        set(value) = prefs.edit().putBoolean(KEY_IS_24_HOUR, value).apply()

    var isMetric: Boolean
        get() = prefs.getBoolean(KEY_IS_METRIC, true)
        set(value) = prefs.edit().putBoolean(KEY_IS_METRIC, value).apply()

    var isLeftWrist: Boolean
        get() = prefs.getBoolean(KEY_IS_LEFT_WRIST, true)
        set(value) = prefs.edit().putBoolean(KEY_IS_LEFT_WRIST, value).apply()

    var antiLostEnabled: Boolean
        get() = prefs.getBoolean(KEY_ANTI_LOST_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_ANTI_LOST_ENABLED, value).apply()

    var alarmsJson: String
        get() = prefs.getString(KEY_ALARMS_JSON, "[]") ?: "[]"
        set(value) = prefs.edit().putString(KEY_ALARMS_JSON, value).apply()

    var alarms: List<StoredAlarm>
        get() = parseAlarmsJson(alarmsJson)
        set(value) {
            alarmsJson = serializeAlarmsJson(value)
        }

    var speakReplyEnabled: Boolean
        get() = prefs.getBoolean(KEY_SPEAK_REPLY, false)
        set(value) = prefs.edit().putBoolean(KEY_SPEAK_REPLY, value).apply()

    var nativeAlexaReplyEnabled: Boolean
        get() = prefs.getBoolean(KEY_NATIVE_ALEXA_REPLY, true)
        set(value) = prefs.edit().putBoolean(KEY_NATIVE_ALEXA_REPLY, value).apply()

    var mirrorReplyToWatch: Boolean
        get() = prefs.getBoolean(KEY_BANNER_FALLBACK_REPLY, false)
        set(value) = prefs.edit().putBoolean(KEY_BANNER_FALLBACK_REPLY, value).apply()

    var voiceDebugOnly: Boolean
        get() = prefs.getBoolean(KEY_VOICE_DEBUG_ONLY, false)
        set(value) = prefs.edit().putBoolean(KEY_VOICE_DEBUG_ONLY, value).apply()

    var voiceLiveMonitor: Boolean
        get() = prefs.getBoolean(KEY_VOICE_LIVE_MONITOR, true)
        set(value) = prefs.edit().putBoolean(KEY_VOICE_LIVE_MONITOR, value).apply()

    var appThemeId: String
        get() = prefs.getString(KEY_APP_THEME_ID, "cyber_oled") ?: "cyber_oled"
        set(value) = prefs.edit().putString(KEY_APP_THEME_ID, value).apply()

    // Auto-stop background service on watch disconnect: -1=Never, 0=Immediate, 2=2m, 5=5m
    var autoStopOnDisconnectMin: Int
        get() = prefs.getInt(KEY_AUTO_STOP_DISCONNECT_MIN, -1)
        set(value) = prefs.edit().putInt(KEY_AUTO_STOP_DISCONNECT_MIN, value).apply()

    var enabledNotificationAppNames: Set<String>
        get() {
            if (!prefs.getBoolean(KEY_NOTIF_PREFS_INITIALIZED, false)) {
                return StoredWatchPreferences.DEFAULT_NOTIFICATION_APPS
            }
            return prefs.getStringSet(KEY_ENABLED_NOTIFICATION_APPS, emptySet())?.toSet() ?: emptySet()
        }
        set(value) = prefs.edit()
            .putBoolean(KEY_NOTIF_PREFS_INITIALIZED, true)
            .putStringSet(KEY_ENABLED_NOTIFICATION_APPS, HashSet(value))
            .apply()

    /**
     * Loads a full immutable snapshot of persisted watch preferences.
     */
    fun load(): StoredWatchPreferences = StoredWatchPreferences(
        raiseToWake = raiseToWake,
        musicControl = musicControl,
        weatherEnabled = weatherEnabled,
        doNotDisturb = doNotDisturb,
        dndStartHour = dndStartHour,
        dndStartMin = dndStartMin,
        dndEndHour = dndEndHour,
        dndEndMin = dndEndMin,
        sedentaryEnabled = sedentaryEnabled,
        sedentaryIntervalMin = sedentaryIntervalMin,
        drinkWaterEnabled = drinkWaterEnabled,
        drinkWaterIntervalMin = drinkWaterIntervalMin,
        continuousHr = continuousHr,
        continuousSpo2 = continuousSpo2,
        stressMonitoring = stressMonitoring,
        stepGoal = stepGoal,
        brightnessPercent = brightnessPercent,
        screenTimeoutSec = screenTimeoutSec,
        is24Hour = is24Hour,
        isMetric = isMetric,
        isLeftWrist = isLeftWrist,
        antiLostEnabled = antiLostEnabled,
        alarms = alarms,
        enabledNotificationAppNames = enabledNotificationAppNames
    )

    /**
     * Persists all fields of [preferences] atomically in a single SharedPreferences edit.
     */
    fun save(preferences: StoredWatchPreferences) {
        prefs.edit()
            .putBoolean(KEY_RAISE_TO_WAKE, preferences.raiseToWake)
            .putBoolean(KEY_MUSIC_CONTROL, preferences.musicControl)
            .putBoolean(KEY_WEATHER_ENABLED, preferences.weatherEnabled)
            .putBoolean(KEY_DND_ENABLED, preferences.doNotDisturb)
            .putInt(KEY_DND_START_HOUR, preferences.dndStartHour.coerceIn(0, 23))
            .putInt(KEY_DND_START_MIN, preferences.dndStartMin.coerceIn(0, 59))
            .putInt(KEY_DND_END_HOUR, preferences.dndEndHour.coerceIn(0, 23))
            .putInt(KEY_DND_END_MIN, preferences.dndEndMin.coerceIn(0, 59))
            .putBoolean(KEY_SEDENTARY_ENABLED, preferences.sedentaryEnabled)
            .putInt(KEY_SEDENTARY_INTERVAL_MIN, preferences.sedentaryIntervalMin.coerceIn(15, 180))
            .putBoolean(KEY_DRINK_WATER_ENABLED, preferences.drinkWaterEnabled)
            .putInt(KEY_DRINK_WATER_INTERVAL_MIN, preferences.drinkWaterIntervalMin.coerceIn(15, 240))
            .putBoolean(KEY_CONTINUOUS_HR, preferences.continuousHr)
            .putBoolean(KEY_CONTINUOUS_SPO2, preferences.continuousSpo2)
            .putBoolean(KEY_STRESS_MONITORING, preferences.stressMonitoring)
            .putInt(KEY_STEP_GOAL, preferences.stepGoal.coerceAtLeast(0))
            .putInt(KEY_BRIGHTNESS_PERCENT, preferences.brightnessPercent.coerceIn(10, 100))
            .putInt(KEY_SCREEN_TIMEOUT_SEC, preferences.screenTimeoutSec.coerceIn(5, 30))
            .putBoolean(KEY_IS_24_HOUR, preferences.is24Hour)
            .putBoolean(KEY_IS_METRIC, preferences.isMetric)
            .putBoolean(KEY_IS_LEFT_WRIST, preferences.isLeftWrist)
            .putBoolean(KEY_ANTI_LOST_ENABLED, preferences.antiLostEnabled)
            .putString(KEY_ALARMS_JSON, serializeAlarmsJson(preferences.alarms))
            .putBoolean(KEY_NOTIF_PREFS_INITIALIZED, true)
            .putStringSet(KEY_ENABLED_NOTIFICATION_APPS, HashSet(preferences.enabledNotificationAppNames))
            .apply()
    }

    /**
     * Returns true when Do Not Disturb is enabled and ([nowHour], [nowMin]) falls
     * inside the configured schedule, including overnight ranges such as 22:00–07:00.
     */
    fun isCurrentlyInDnd(nowHour: Int, nowMin: Int): Boolean {
        if (!doNotDisturb) return false
        return isWithinDndWindow(
            nowHour = nowHour,
            nowMin = nowMin,
            startHour = dndStartHour,
            startMin = dndStartMin,
            endHour = dndEndHour,
            endMin = dndEndMin
        )
    }

    private fun serializeAlarmsJson(list: List<StoredAlarm>): String {
        val array = JSONArray()
        for (alarm in list) {
            val obj = JSONObject()
                .put("index", alarm.index.coerceIn(0, 9))
                .put("enabled", alarm.enabled)
                .put("hour", alarm.hour.coerceIn(0, 23))
                .put("minute", alarm.minute.coerceIn(0, 59))
                .put("repeatMask", alarm.repeatMask and 0x7F)
            array.put(obj)
        }
        return array.toString()
    }

    private fun parseAlarmsJson(json: String): List<StoredAlarm> {
        return try {
            val array = JSONArray(json)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    add(
                        StoredAlarm(
                            index = obj.optInt("index", i).coerceIn(0, 9),
                            enabled = obj.optBoolean("enabled", false),
                            hour = obj.optInt("hour", 7).coerceIn(0, 23),
                            minute = obj.optInt("minute", 0).coerceIn(0, 59),
                            repeatMask = obj.optInt("repeatMask", 0x7F) and 0x7F
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        const val PREFS_NAME = "openxtend_watch_settings"
        const val MAX_NOTIFICATION_HISTORY = 25

        private const val KEY_RAISE_TO_WAKE = "raise_to_wake"
        private const val KEY_MUSIC_CONTROL = "music_control"
        private const val KEY_WEATHER_ENABLED = "weather_enabled"
        private const val KEY_DND_ENABLED = "dnd_enabled"
        private const val KEY_DND_START_HOUR = "dnd_start_hour"
        private const val KEY_DND_START_MIN = "dnd_start_min"
        private const val KEY_DND_END_HOUR = "dnd_end_hour"
        private const val KEY_DND_END_MIN = "dnd_end_min"
        private const val KEY_SEDENTARY_ENABLED = "sedentary_enabled"
        private const val KEY_SEDENTARY_INTERVAL_MIN = "sedentary_interval_min"
        private const val KEY_DRINK_WATER_ENABLED = "drink_water_enabled"
        private const val KEY_DRINK_WATER_INTERVAL_MIN = "drink_water_interval_min"
        private const val KEY_CONTINUOUS_HR = "continuous_hr"
        private const val KEY_CONTINUOUS_SPO2 = "continuous_spo2"
        private const val KEY_STRESS_MONITORING = "stress_monitoring"
        private const val KEY_STEP_GOAL = "step_goal"
        private const val KEY_BRIGHTNESS_PERCENT = "brightness_percent"
        private const val KEY_SCREEN_TIMEOUT_SEC = "screen_timeout_sec"
        private const val KEY_IS_24_HOUR = "is_24_hour"
        private const val KEY_IS_METRIC = "is_metric"
        private const val KEY_IS_LEFT_WRIST = "is_left_wrist"
        private const val KEY_ANTI_LOST_ENABLED = "anti_lost_enabled"
        private const val KEY_ALARMS_JSON = "alarms_json"
        private const val KEY_ENABLED_NOTIFICATION_APPS = "enabled_notification_app_names"
        private const val KEY_NOTIF_PREFS_INITIALIZED = "notif_prefs_initialized"
        private const val KEY_SPEAK_REPLY = "voice_speak_reply"
        private const val KEY_NATIVE_ALEXA_REPLY = "voice_native_alexa_reply"
        private const val KEY_BANNER_FALLBACK_REPLY = "voice_banner_fallback_reply"
        private const val KEY_VOICE_DEBUG_ONLY = "voice_debug_only"
        private const val KEY_VOICE_LIVE_MONITOR = "voice_live_monitor"
        private const val KEY_APP_THEME_ID = "app_theme_id"
        private const val KEY_AUTO_STOP_DISCONNECT_MIN = "auto_stop_disconnect_min"

        private val _notificationHistory =
            MutableStateFlow<List<NotificationHistoryEntry>>(emptyList())

        /**
         * Observable ring buffer of up to [MAX_NOTIFICATION_HISTORY] most recent
         * forwarded notifications (newest first).
         */
        val notificationHistory: StateFlow<List<NotificationHistoryEntry>> =
            _notificationHistory.asStateFlow()

        /**
         * Appends a forwarded notification to the front of the shared ring buffer,
         * retaining at most [MAX_NOTIFICATION_HISTORY] entries.
         */
        fun recordNotification(
            appName: String,
            title: String,
            text: String,
            timestampMs: Long = System.currentTimeMillis()
        ) {
            val entry = NotificationHistoryEntry(
                timestampMs = timestampMs,
                appName = appName,
                title = title,
                text = text
            )
            _notificationHistory.update { current ->
                (listOf(entry) + current).take(MAX_NOTIFICATION_HISTORY)
            }
        }

        /**
         * Clears all entries from the in-memory notification history buffer.
         */
        fun clearNotificationHistory() {
            _notificationHistory.value = emptyList()
        }

        /**
         * Pure helper evaluating whether ([nowHour], [nowMin]) lies inside the
         * half-open window [start, end). Supports both same-day windows
         * (e.g. 09:00–17:00) and overnight windows crossing midnight (e.g. 22:00–07:00).
         * A zero-length window (start == end) returns false.
         */
        fun isWithinDndWindow(
            nowHour: Int,
            nowMin: Int,
            startHour: Int,
            startMin: Int,
            endHour: Int,
            endMin: Int
        ): Boolean {
            val now = nowHour.coerceIn(0, 23) * 60 + nowMin.coerceIn(0, 59)
            val start = startHour.coerceIn(0, 23) * 60 + startMin.coerceIn(0, 59)
            val end = endHour.coerceIn(0, 23) * 60 + endMin.coerceIn(0, 59)

            return when {
                start == end -> false
                start < end -> now in start until end
                else -> now >= start || now < end
            }
        }
    }
}

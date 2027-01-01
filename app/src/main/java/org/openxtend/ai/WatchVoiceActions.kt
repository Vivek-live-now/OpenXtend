package org.openxtend.ai

import org.openxtend.data.estimateActiveCalories
import org.openxtend.model.WatchInfo
import java.util.Locale

enum class WatchVoiceSetting(val label: String) {
    DND("DND"),
    RAISE_TO_WAKE("Raise to Wake"),
    MUSIC_CONTROL("Music Control"),
    CONTINUOUS_HR("Continuous HR"),
    CONTINUOUS_SPO2("Continuous SpO2"),
    STRESS_MONITORING("Stress Monitoring"),
    METRIC_UNITS("Metric Units"),
    CLOCK_24H("24-Hour Clock")
}

enum class TelemetryMetric {
    ALL, STEPS, HEART_RATE, BATTERY, SPO2, STRESS, SLEEP, CALORIES, WEATHER
}

enum class ReminderKind(val label: String) {
    SEDENTARY("Move Reminder"),
    DRINK_WATER("Drink Water Reminder")
}

/**
 * Validated, safety-filtered watch/phone actions triggered by Gemini Function Calling.
 *
 * HARD SAFETY EXCLUSIONS (never declared, never accepted):
 * - 0x03 0x27 (Factory Default / screen timeout)
 * - 0xF0 0x01 / 0xF0 0x03 / 0xF0 0x02 (Reboot / Shutdown / Factory Reset)
 * - 0x03 0x22 (Wrist L/R orientation / legacy anti-lost)
 * - 0x03 0x30 (Notification switch / legacy HR warning)
 * - V3 0x0008 op=2 (Delete watch face)
 */
sealed class WatchVoiceAction {
    data class ToggleSetting(val setting: WatchVoiceSetting, val enabled: Boolean) : WatchVoiceAction()
    data class SetBrightness(val levelPercent: Int) : WatchVoiceAction()
    data class SwitchWatchFace(val faceName: String) : WatchVoiceAction()
    data class GetTelemetry(val metric: TelemetryMetric) : WatchVoiceAction()
    data class SetReminderSchedule(
        val kind: ReminderKind,
        val enabled: Boolean,
        val intervalMinutes: Int
    ) : WatchVoiceAction()
    data class SetWatchAlarm(
        val hour: Int,
        val minute: Int,
        val enabled: Boolean = true,
        val repeatDaily: Boolean = false,
        val slot: Int = 0,
        val name: String = ""
    ) : WatchVoiceAction()
    object FindPhone : WatchVoiceAction()
    object FindWatch : WatchVoiceAction()
    object SyncWatch : WatchVoiceAction()
}

data class WatchVoiceContext(
    val watchInfo: WatchInfo? = null,
    val installedDialNames: List<String> = emptyList(),
    val alarmSummaries: List<String> = emptyList(),
    val weightKg: Int = 68,
    val enableWatchTools: Boolean = true
)

sealed class GeminiTurnResult {
    data class TextReply(val text: String) : GeminiTurnResult()
    data class ActionCall(
        val action: WatchVoiceAction,
        val spokenTranscript: String = ""
    ) : GeminiTurnResult()
}

object WatchVoiceActions {

    val FORBIDDEN_TOOL_NAMES: Set<String> = setOf(
        "factory_reset", "reset_watch", "wipe_watch", "reboot_watch",
        "shutdown_watch", "power_off", "delete_watch_face", "set_screen_timeout",
        "set_wrist_hand", "set_anti_lost", "set_hr_warning", "set_notice_alert"
    )

    /**
     * Builds the exact Gemini `v1beta` `tools` JSON array literal with tight enums.
     * Pure Kotlin so unit tests can inspect schemas without Android `org.json` stubs.
     */
    const val TOOLS_JSON: String = """[
  {
    "functionDeclarations": [
      {
        "name": "toggle_watch_setting",
        "description": "Enable or disable a safe smartwatch hardware toggle (DND, raise to wake, music control, continuous HR/SpO2/stress, metric units, or 24-hour clock).",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "setting": {
              "type": "STRING",
              "enum": ["DND", "RAISE_TO_WAKE", "MUSIC_CONTROL", "CONTINUOUS_HR", "CONTINUOUS_SPO2", "STRESS_MONITORING", "METRIC_UNITS", "CLOCK_24H"]
            },
            "enabled": { "type": "BOOLEAN" }
          },
          "required": ["setting", "enabled"]
        }
      },
      {
        "name": "set_watch_brightness",
        "description": "Set the smartwatch screen brightness percentage (10 to 100).",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "level_percent": { "type": "INTEGER", "description": "Brightness 10-100 (dim=20, medium=50, bright/max=100)." }
          },
          "required": ["level_percent"]
        }
      },
      {
        "name": "switch_watch_face",
        "description": "Switch the active watch face to an installed dial name on the watch. Never deletes faces.",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "face_name": { "type": "STRING", "description": "Watch face name or partial match (e.g. jarvis, neko, local_1)." }
          },
          "required": ["face_name"]
        }
      },
      {
        "name": "get_watch_telemetry",
        "description": "Read live smartwatch telemetry (steps, heart rate, battery, SpO2, stress, sleep, active calories, weather, or all).",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "metric": {
              "type": "STRING",
              "enum": ["ALL", "STEPS", "HEART_RATE", "BATTERY", "SPO2", "STRESS", "SLEEP", "CALORIES", "WEATHER"]
            }
          },
          "required": ["metric"]
        }
      },
      {
        "name": "set_reminder_schedule",
        "description": "Enable, disable, or change the recurring interval for sedentary/move (03 20) or drink water (03 60) reminders.",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "kind": { "type": "STRING", "enum": ["SEDENTARY", "DRINK_WATER"] },
            "enabled": { "type": "BOOLEAN" },
            "interval_minutes": { "type": "INTEGER", "description": "Repeat interval in minutes (15 to 180)." }
          },
          "required": ["kind", "enabled"]
        }
      },
      {
        "name": "set_watch_alarm",
        "description": "Set an exact HH:MM watch alarm (24-hour) using V3 0x000E. Use this for alarms or 'remind me in 20 minutes' resolved against current local time.",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "hour": { "type": "INTEGER", "description": "Hour in 24-hour format (0-23)." },
            "minute": { "type": "INTEGER", "description": "Minute (0-59)." },
            "enabled": { "type": "BOOLEAN" },
            "repeat_daily": { "type": "BOOLEAN" },
            "slot": { "type": "INTEGER", "description": "Optional alarm slot 0-9 (default 0)." },
            "name": { "type": "STRING", "description": "Optional short alarm label (max 23 chars)." }
          },
          "required": ["hour", "minute"]
        }
      },
      {
        "name": "find_phone",
        "description": "Ring and vibrate the paired phone to locate it.",
        "parameters": { "type": "OBJECT", "properties": {} }
      },
      {
        "name": "find_watch",
        "description": "Vibrate the watch to locate it.",
        "parameters": { "type": "OBJECT", "properties": {} }
      },
      {
        "name": "sync_watch",
        "description": "Refresh time, battery, steps, and V3 health readings from the watch.",
        "parameters": { "type": "OBJECT", "properties": {} }
      }
    ]
  }
]"""

    fun buildContextSnippet(ctx: WatchVoiceContext?): String {
        if (ctx == null) return ""
        val parts = mutableListOf<String>()
        ctx.watchInfo?.let { info ->
            val activeKcal = estimateActiveCalories(info.liveSteps, ctx.weightKg)
            parts.add(
                "Watch state: batt=${info.batteryPercent}%, steps=${info.liveSteps}, " +
                    "activeKcal=$activeKcal (totalInclBmr=${info.liveCalories}), " +
                    "hr=${info.liveHeartRate}, spo2=${info.liveSpo2}, stress=${info.liveStress}" +
                    if (info.lastWeatherSummary.isNotBlank()) ", weather='${info.lastWeatherSummary}'" else ""
            )
        }
        if (ctx.installedDialNames.isNotEmpty()) {
            parts.add("Installed faces: ${ctx.installedDialNames.joinToString(", ")}")
        }
        if (ctx.alarmSummaries.isNotEmpty()) {
            parts.add("Watch alarms: ${ctx.alarmSummaries.joinToString(", ")}")
        } else {
            parts.add("Watch alarms: none set")
        }
        return if (parts.isEmpty()) "" else parts.joinToString(". ") + ". "
    }

    /**
     * Parses a Gemini `functionCall` `(name, args)` map strictly against the allowlist.
     * Any unknown or forbidden command returns `null`.
     */
    fun parseFunctionCall(name: String, args: Map<String, Any?>): WatchVoiceAction? {
        val cleanName = name.trim().lowercase(Locale.US)
        if (cleanName in FORBIDDEN_TOOL_NAMES) return null

        return when (cleanName) {
            "toggle_watch_setting" -> {
                val settingStr = args["setting"]?.toString()?.trim()?.uppercase(Locale.US) ?: return null
                val setting = WatchVoiceSetting.entries.firstOrNull { it.name == settingStr } ?: return null
                val enabled = asBoolean(args["enabled"]) ?: return null
                WatchVoiceAction.ToggleSetting(setting, enabled)
            }
            "set_watch_brightness" -> {
                val level = asInt(args["level_percent"]) ?: return null
                WatchVoiceAction.SetBrightness(level.coerceIn(10, 100))
            }
            "switch_watch_face" -> {
                val face = args["face_name"]?.toString()?.trim().orEmpty()
                if (face.isBlank()) null else WatchVoiceAction.SwitchWatchFace(face)
            }
            "get_watch_telemetry" -> {
                val mStr = args["metric"]?.toString()?.trim()?.uppercase(Locale.US) ?: "ALL"
                val metric = TelemetryMetric.entries.firstOrNull { it.name == mStr } ?: TelemetryMetric.ALL
                WatchVoiceAction.GetTelemetry(metric)
            }
            "set_reminder_schedule" -> {
                val kStr = args["kind"]?.toString()?.trim()?.uppercase(Locale.US) ?: return null
                val kind = ReminderKind.entries.firstOrNull { it.name == kStr } ?: return null
                val enabled = asBoolean(args["enabled"]) ?: true
                val defaultInterval = if (kind == ReminderKind.DRINK_WATER) 90 else 60
                val maxInterval = if (kind == ReminderKind.DRINK_WATER) 240 else 180
                val interval = (asInt(args["interval_minutes"]) ?: defaultInterval).coerceIn(15, maxInterval)
                WatchVoiceAction.SetReminderSchedule(kind, enabled, interval)
            }
            "set_watch_alarm" -> {
                val hour = asInt(args["hour"])?.coerceIn(0, 23) ?: return null
                val minute = asInt(args["minute"])?.coerceIn(0, 59) ?: return null
                val enabled = asBoolean(args["enabled"]) ?: true
                val repeatDaily = asBoolean(args["repeat_daily"]) ?: false
                val slot = (asInt(args["slot"]) ?: 0).coerceIn(0, 9)
                val label = args["name"]?.toString()?.trim().orEmpty().take(23)
                WatchVoiceAction.SetWatchAlarm(hour, minute, enabled, repeatDaily, slot, label)
            }
            "find_phone" -> WatchVoiceAction.FindPhone
            "find_watch" -> WatchVoiceAction.FindWatch
            "sync_watch" -> WatchVoiceAction.SyncWatch
            else -> null
        }
    }

    /**
     * Fuzzy-matches a spoken watch face name (e.g. `"Jarvis"`, `"Neko"`, `"stock 1"`)
     * against the live list returned by `V3 0x0006`.
     */
    fun matchWatchFaceName(query: String, installedNames: List<String>): String? {
        if (installedNames.isEmpty() || query.isBlank()) return null
        val qLow = query.trim().lowercase(Locale.US)
        val qNorm = qLow.replace(Regex("[^a-z0-9]"), "")

        // 1. Exact match (with or without .iwf)
        installedNames.firstOrNull {
            val n = it.lowercase(Locale.US)
            n == qLow || n.removeSuffix(".iwf") == qLow
        }?.let { return it }

        // 2. Direct substring match
        installedNames.firstOrNull { it.lowercase(Locale.US).contains(qLow) }?.let { return it }

        // 3. Normalized alphanumeric match ("jarvis" matches "j_a_r_v_i_s_1.iwf")
        if (qNorm.isNotEmpty()) {
            installedNames.firstOrNull {
                it.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "").contains(qNorm)
            }?.let { return it }
        }
        return null
    }

    fun formatTelemetryReply(
        metric: TelemetryMetric,
        info: WatchInfo?,
        weightKg: Int = 68
    ): String {
        if (info == null) return "Watch is not connected."
        val activeKcal = estimateActiveCalories(info.liveSteps, weightKg)
        return when (metric) {
            TelemetryMetric.BATTERY -> {
                if (info.batteryPercent > 0) {
                    "Battery: ${info.batteryPercent}%" + if (info.isCharging) " (charging)." else "."
                } else "Battery reading unavailable."
            }
            TelemetryMetric.STEPS -> "Steps: ${info.liveSteps} | Active: $activeKcal kcal."
            TelemetryMetric.HEART_RATE -> {
                if (info.liveHeartRate > 0) "Heart rate: ${info.liveHeartRate} bpm." else "No recent heart rate."
            }
            TelemetryMetric.SPO2 -> {
                if (info.liveSpo2 > 0) "SpO2: ${info.liveSpo2}%." else "No recent SpO2 reading."
            }
            TelemetryMetric.STRESS -> {
                if (info.liveStress > 0) "Stress: ${info.liveStress}." else "No recent stress reading."
            }
            TelemetryMetric.SLEEP -> {
                if (info.sleepMinutes > 0) "Sleep: ${info.sleepMinutes / 60}h ${info.sleepMinutes % 60}m." else "No sleep data synced yet."
            }
            TelemetryMetric.CALORIES -> {
                if (info.liveCalories > 0) {
                    "Active: $activeKcal kcal (total incl. BMR: ${info.liveCalories})."
                } else {
                    "Active: $activeKcal kcal."
                }
            }
            TelemetryMetric.WEATHER -> {
                if (info.lastWeatherSummary.isNotBlank()) "Weather: ${info.lastWeatherSummary}." else "Weather not synced yet."
            }
            TelemetryMetric.ALL -> buildString {
                append("Batt ${info.batteryPercent}%")
                append(" | Steps ${info.liveSteps}")
                append(" | $activeKcal kcal")
                if (info.liveHeartRate > 0) append(" | HR ${info.liveHeartRate}")
                if (info.liveSpo2 > 0) append(" | SpO2 ${info.liveSpo2}%")
            }
        }
    }

    fun formatAlarmTime(hour: Int, minute: Int): String {
        val h12 = when {
            hour == 0 -> 12
            hour > 12 -> hour - 12
            else -> hour
        }
        val ampm = if (hour < 12) "AM" else "PM"
        return String.format(Locale.US, "%d:%02d %s", h12, minute, ampm)
    }

    private fun asBoolean(raw: Any?): Boolean? = when (raw) {
        is Boolean -> raw
        is String -> when (raw.trim().lowercase(Locale.US)) {
            "true", "1", "yes", "on" -> true
            "false", "0", "no", "off" -> false
            else -> null
        }
        is Number -> raw.toInt() != 0
        else -> null
    }

    private fun asInt(raw: Any?): Int? = when (raw) {
        is Number -> raw.toInt()
        is String -> raw.trim().toDoubleOrNull()?.toInt()
        else -> null
    }
}

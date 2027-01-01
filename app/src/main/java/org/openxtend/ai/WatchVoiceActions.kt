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

enum class PhoneMediaCommand(val label: String) {
    PLAY("Play"),
    PAUSE("Pause"),
    PLAY_PAUSE("Play/Pause"),
    NEXT("Next"),
    PREVIOUS("Previous"),
    VOLUME_UP("Volume Up"),
    VOLUME_DOWN("Volume Down"),
    MUTE("Mute")
}

enum class PhoneAppTarget(val label: String) {
    CAMERA("Camera"),
    MAPS("Maps"),
    SPOTIFY("Spotify"),
    YOUTUBE("YouTube"),
    YT_MUSIC("YouTube Music"),
    WHATSAPP("WhatsApp"),
    TELEGRAM("Telegram"),
    INSTAGRAM("Instagram"),
    CHROME("Chrome"),
    GMAIL("Gmail"),
    MESSAGES("Messages"),
    PHONE("Phone"),
    CLOCK("Clock"),
    SETTINGS("Settings"),
    CALCULATOR("Calculator"),
    CALENDAR("Calendar")
}

enum class PhoneRingerMode(val label: String) {
    NORMAL("Normal"),
    VIBRATE("Vibrate"),
    SILENT("Silent")
}

enum class SystemPanelTarget(val label: String) {
    WIFI("Wi-Fi"),
    BLUETOOTH("Bluetooth"),
    HOTSPOT("Hotspot"),
    AIRPLANE("Airplane Mode"),
    DISPLAY("Display"),
    SOUND("Sound"),
    BATTERY("Battery"),
    NOTIFICATIONS("Notifications")
}

/**
 * Validated, safety-filtered watch/phone/JARVIS actions triggered by Gemini Function Calling
 * or the offline fast-path router.
 *
 * HARD SAFETY EXCLUSIONS (never declared, never accepted):
 * - 0x03 0x27 (Factory Default / screen timeout)
 * - 0xF0 0x01 / 0xF0 0x03 / 0xF0 0x02 (Reboot / Shutdown / Factory Reset)
 * - 0x03 0x22 (Wrist L/R orientation / legacy anti-lost)
 * - 0x03 0x30 (Notification switch / legacy HR warning)
 * - V3 0x0008 op=2 (Delete watch face)
 */
sealed class WatchVoiceAction {
    // Watch BLE tools (9)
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

    // Phone control tools (12)
    data class ControlPhoneMedia(val command: PhoneMediaCommand) : WatchVoiceAction()
    data class SetFlashlight(val enabled: Boolean) : WatchVoiceAction()
    object GetPhoneBattery : WatchVoiceAction()
    data class SetPhoneTimer(val seconds: Int, val label: String = "") : WatchVoiceAction()
    data class SetPhoneAlarm(val hour: Int, val minute: Int, val label: String = "") : WatchVoiceAction()
    data class GetNotifications(val count: Int = 5) : WatchVoiceAction()
    data class ReplyLastNotification(val message: String, val sender: String = "") : WatchVoiceAction()
    data class SetRingerMode(val mode: PhoneRingerMode) : WatchVoiceAction()
    data class OpenSystemPanel(val panel: SystemPanelTarget) : WatchVoiceAction()
    data class GetCalendarEvents(val daysAhead: Int = 2) : WatchVoiceAction()
    data class OpenPhoneApp(val app: PhoneAppTarget) : WatchVoiceAction()
    data class WebSearch(val query: String) : WatchVoiceAction()

    // Memory, Modes & Smart Home tools (5)
    data class SaveNote(val text: String) : WatchVoiceAction()
    data class ListNotes(val query: String = "") : WatchVoiceAction()
    data class DeleteNote(val queryOrIndex: String) : WatchVoiceAction()
    data class ActivateMode(val name: String) : WatchVoiceAction()
    data class TriggerWebhook(val name: String) : WatchVoiceAction()
}

data class WatchVoiceContext(
    val watchInfo: WatchInfo? = null,
    val installedDialNames: List<String> = emptyList(),
    val alarmSummaries: List<String> = emptyList(),
    val healthTrendSummary: String = "",
    val recentNotificationsSummary: String = "",
    val memoryNotes: List<String> = emptyList(),
    val availableModes: List<String> = emptyList(),
    val availableWebhooks: List<String> = emptyList(),
    val userName: String = "",
    val persona: JarvisPersona = JarvisPersona.JARVIS,
    val customPersonaPrompt: String = "",
    val language: JarvisLanguage = JarvisLanguage.ENGLISH,
    val maxWords: Int = 35,
    val weightKg: Int = 68,
    val enableWatchTools: Boolean = true
)

sealed class GeminiTurnResult {
    data class TextReply(val text: String, val grounded: Boolean = false) : GeminiTurnResult()
    data class ActionCall(
        val actions: List<WatchVoiceAction>,
        val spokenTranscript: String = ""
    ) : GeminiTurnResult() {
        constructor(action: WatchVoiceAction, spokenTranscript: String = "") : this(listOf(action), spokenTranscript)
        val action: WatchVoiceAction get() = actions.first()
    }
}

object WatchVoiceActions {

    val FORBIDDEN_TOOL_NAMES: Set<String> = setOf(
        "factory_reset", "reset_watch", "wipe_watch", "reboot_watch",
        "shutdown_watch", "power_off", "delete_watch_face", "set_screen_timeout",
        "set_wrist_hand", "set_anti_lost", "set_hr_warning", "set_notice_alert"
    )

    /**
     * Exact Gemini `v1beta` `tools` JSON array literal with tight enums (21 safe tools).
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
      },
      {
        "name": "control_phone_media",
        "description": "Control music playback or media volume on the paired phone.",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "command": {
              "type": "STRING",
              "enum": ["PLAY", "PAUSE", "PLAY_PAUSE", "NEXT", "PREVIOUS", "VOLUME_UP", "VOLUME_DOWN", "MUTE"]
            }
          },
          "required": ["command"]
        }
      },
      {
        "name": "set_flashlight",
        "description": "Turn the phone rear flashlight/torch on or off.",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "enabled": { "type": "BOOLEAN" }
          },
          "required": ["enabled"]
        }
      },
      {
        "name": "get_phone_battery",
        "description": "Check the paired phone battery percentage and charging state.",
        "parameters": { "type": "OBJECT", "properties": {} }
      },
      {
        "name": "set_phone_timer",
        "description": "Start a countdown timer in the phone Clock app.",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "seconds": { "type": "INTEGER", "description": "Countdown length in seconds (5 to 86400)." },
            "label": { "type": "STRING", "description": "Optional timer label." }
          },
          "required": ["seconds"]
        }
      },
      {
        "name": "set_phone_alarm",
        "description": "Set an alarm in the phone Clock app (HH:MM 24-hour).",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "hour": { "type": "INTEGER", "description": "Hour 0-23." },
            "minute": { "type": "INTEGER", "description": "Minute 0-59." },
            "label": { "type": "STRING" }
          },
          "required": ["hour", "minute"]
        }
      },
      {
        "name": "get_notifications",
        "description": "Read a brief digest of recent phone notifications (WhatsApp, SMS, Telegram, etc.).",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "count": { "type": "INTEGER", "description": "How many recent messages (1 to 10)." }
          }
        }
      },
      {
        "name": "open_phone_app",
        "description": "Launch a common app on the paired phone.",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "app": {
              "type": "STRING",
              "enum": ["CAMERA", "MAPS", "SPOTIFY", "YOUTUBE", "YT_MUSIC", "WHATSAPP", "TELEGRAM", "INSTAGRAM", "CHROME", "GMAIL", "MESSAGES", "PHONE", "CLOCK", "SETTINGS", "CALCULATOR", "CALENDAR"]
            }
          },
          "required": ["app"]
        }
      },
      {
        "name": "reply_last_notification",
        "description": "Send a quick reply to the latest replyable phone notification (WhatsApp, Telegram, SMS, etc.). Only call when user explicitly asks to reply.",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "message": { "type": "STRING", "description": "Reply text to send." },
            "sender": { "type": "STRING", "description": "Optional sender or app hint (e.g. 'Mom' or 'WhatsApp')." }
          },
          "required": ["message"]
        }
      },
      {
        "name": "set_ringer_mode",
        "description": "Set the phone ringer profile to Normal (ring), Vibrate, or Silent.",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "mode": { "type": "STRING", "enum": ["NORMAL", "VIBRATE", "SILENT"] }
          },
          "required": ["mode"]
        }
      },
      {
        "name": "open_system_panel",
        "description": "Open a phone quick-settings panel (Wi-Fi, Bluetooth, Hotspot, Airplane Mode, Display, Sound, Battery, Notifications).",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "panel": { "type": "STRING", "enum": ["WIFI", "BLUETOOTH", "HOTSPOT", "AIRPLANE", "DISPLAY", "SOUND", "BATTERY", "NOTIFICATIONS"] }
          },
          "required": ["panel"]
        }
      },
      {
        "name": "get_calendar_events",
        "description": "Read upcoming events from the phone's built-in calendar.",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "days_ahead": { "type": "INTEGER", "description": "How many days ahead to check (1 to 14)." }
          }
        }
      },
      {
        "name": "web_search",
        "description": "Search live Google web results for real-time news, cricket/sports scores, stock/crypto prices, recent events, or anything requiring current online information.",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "query": { "type": "STRING", "description": "Concise web search query." }
          },
          "required": ["query"]
        }
      },
      {
        "name": "save_note",
        "description": "Save a short personal memory note (e.g. 'parked at B2', 'buy milk', 'remember gate code').",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "text": { "type": "STRING", "description": "Note text to remember (max 240 chars)." }
          },
          "required": ["text"]
        }
      },
      {
        "name": "list_notes",
        "description": "List saved personal memory notes, optionally filtered by keyword.",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "query": { "type": "STRING" }
          }
        }
      },
      {
        "name": "delete_note",
        "description": "Delete a saved personal memory note by keyword or 1-based index.",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "query_or_index": { "type": "STRING" }
          },
          "required": ["query_or_index"]
        }
      },
      {
        "name": "activate_mode",
        "description": "Activate a bundled multi-setting macro mode (e.g. Sleep, Focus, Gym, Morning, or custom user mode).",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "name": { "type": "STRING" }
          },
          "required": ["name"]
        }
      },
      {
        "name": "trigger_webhook",
        "description": "Trigger a user-configured smart home or PC webhook (Home Assistant, ntfy, IFTTT).",
        "parameters": {
          "type": "OBJECT",
          "properties": {
            "name": { "type": "STRING" }
          },
          "required": ["name"]
        }
      }
    ]
  }
]"""

    fun buildPersonaInstruction(ctx: WatchVoiceContext?): String {
        if (ctx == null) {
            return "Provide plain-text answers (no markdown or asterisks) under 35 words for a smartwatch screen."
        }
        val sb = StringBuilder()
        if (ctx.userName.isNotBlank()) {
            sb.append("User's name: ${ctx.userName.trim()}. Address them naturally when fitting. ")
        }
        val personaLine = when (ctx.persona) {
            JarvisPersona.CUSTOM -> ctx.customPersonaPrompt.trim().ifEmpty { JarvisPersona.JARVIS.instruction }
            else -> ctx.persona.instruction
        }
        if (personaLine.isNotBlank()) {
            sb.append(personaLine).append(" ")
        }
        sb.append(ctx.language.instruction).append(" ")
        sb.append("Provide plain-text answers (no markdown or asterisks) under ${ctx.maxWords.coerceIn(15, 80)} words, readable on a smartwatch.")
        return sb.toString()
    }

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
        if (ctx.healthTrendSummary.isNotBlank()) {
            parts.add("7d health trend: ${ctx.healthTrendSummary}")
        }
        if (ctx.installedDialNames.isNotEmpty()) {
            parts.add("Installed faces: ${ctx.installedDialNames.joinToString(", ")}")
        }
        if (ctx.alarmSummaries.isNotEmpty()) {
            parts.add("Watch alarms: ${ctx.alarmSummaries.joinToString(", ")}")
        } else {
            parts.add("Watch alarms: none set")
        }
        if (ctx.memoryNotes.isNotEmpty()) {
            parts.add("Saved notes: ${ctx.memoryNotes.take(8).joinToString(" | ")}")
        }
        if (ctx.availableModes.isNotEmpty()) {
            parts.add("Modes: ${ctx.availableModes.joinToString(", ")}")
        }
        if (ctx.availableWebhooks.isNotEmpty()) {
            parts.add("Webhooks: ${ctx.availableWebhooks.joinToString(", ")}")
        }
        if (ctx.recentNotificationsSummary.isNotBlank()) {
            parts.add("Recent notifications: ${ctx.recentNotificationsSummary}")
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

            // Phone controls
            "control_phone_media" -> {
                val cStr = args["command"]?.toString()?.trim()?.uppercase(Locale.US) ?: return null
                val cmd = PhoneMediaCommand.entries.firstOrNull { it.name == cStr } ?: return null
                WatchVoiceAction.ControlPhoneMedia(cmd)
            }
            "set_flashlight" -> {
                val enabled = asBoolean(args["enabled"]) ?: return null
                WatchVoiceAction.SetFlashlight(enabled)
            }
            "get_phone_battery" -> WatchVoiceAction.GetPhoneBattery
            "set_phone_timer" -> {
                val secs = (asInt(args["seconds"]) ?: return null).coerceIn(5, 86_400)
                val label = args["label"]?.toString()?.trim().orEmpty().take(40)
                WatchVoiceAction.SetPhoneTimer(secs, label)
            }
            "set_phone_alarm" -> {
                val hour = asInt(args["hour"])?.coerceIn(0, 23) ?: return null
                val minute = asInt(args["minute"])?.coerceIn(0, 59) ?: return null
                val label = args["label"]?.toString()?.trim().orEmpty().take(40)
                WatchVoiceAction.SetPhoneAlarm(hour, minute, label)
            }
            "get_notifications" -> {
                val count = (asInt(args["count"]) ?: 5).coerceIn(1, 10)
                WatchVoiceAction.GetNotifications(count)
            }
            "open_phone_app" -> {
                val aStr = args["app"]?.toString()?.trim()?.uppercase(Locale.US) ?: return null
                val app = PhoneAppTarget.entries.firstOrNull { it.name == aStr } ?: return null
                WatchVoiceAction.OpenPhoneApp(app)
            }
            "reply_last_notification" -> {
                val msg = args["message"]?.toString()?.trim().orEmpty().take(200)
                val sender = args["sender"]?.toString()?.trim().orEmpty().take(60)
                if (msg.isBlank()) null else WatchVoiceAction.ReplyLastNotification(msg, sender)
            }
            "set_ringer_mode" -> {
                val mStr = args["mode"]?.toString()?.trim()?.uppercase(Locale.US) ?: return null
                val mode = PhoneRingerMode.entries.firstOrNull { it.name == mStr } ?: return null
                WatchVoiceAction.SetRingerMode(mode)
            }
            "open_system_panel" -> {
                val pStr = args["panel"]?.toString()?.trim()?.uppercase(Locale.US) ?: return null
                val panel = SystemPanelTarget.entries.firstOrNull { it.name == pStr } ?: return null
                WatchVoiceAction.OpenSystemPanel(panel)
            }
            "get_calendar_events" -> {
                val days = (asInt(args["days_ahead"]) ?: 2).coerceIn(1, 14)
                WatchVoiceAction.GetCalendarEvents(days)
            }
            "web_search" -> {
                val q = args["query"]?.toString()?.trim().orEmpty().take(160)
                if (q.isBlank()) null else WatchVoiceAction.WebSearch(q)
            }

            // Memory, Modes & Smart Home
            "save_note" -> {
                val text = args["text"]?.toString()?.trim().orEmpty().take(240)
                if (text.isBlank()) null else WatchVoiceAction.SaveNote(text)
            }
            "list_notes" -> {
                val query = args["query"]?.toString()?.trim().orEmpty()
                WatchVoiceAction.ListNotes(query)
            }
            "delete_note" -> {
                val q = args["query_or_index"]?.toString()?.trim().orEmpty()
                if (q.isBlank()) null else WatchVoiceAction.DeleteNote(q)
            }
            "activate_mode" -> {
                val mode = args["name"]?.toString()?.trim().orEmpty()
                if (mode.isBlank()) null else WatchVoiceAction.ActivateMode(mode)
            }
            "trigger_webhook" -> {
                val hook = args["name"]?.toString()?.trim().orEmpty()
                if (hook.isBlank()) null else WatchVoiceAction.TriggerWebhook(hook)
            }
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

        installedNames.firstOrNull {
            val n = it.lowercase(Locale.US)
            n == qLow || n.removeSuffix(".iwf") == qLow
        }?.let { return it }

        installedNames.firstOrNull { it.lowercase(Locale.US).contains(qLow) }?.let { return it }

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

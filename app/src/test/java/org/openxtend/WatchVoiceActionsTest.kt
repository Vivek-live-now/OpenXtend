package org.openxtend.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openxtend.model.WatchInfo
import org.openxtend.watchface.IwfContainerCodec

class WatchVoiceActionsTest {

    @Test
    fun toolsJsonIsValidAndExcludesAllDangerousOpcodes() {
        @Suppress("UNCHECKED_CAST")
        val tools = IwfContainerCodec.parseJson(WatchVoiceActions.TOOLS_JSON) as List<Map<String, Any?>>
        assertEquals(1, tools.size)
        @Suppress("UNCHECKED_CAST")
        val decls = tools[0]["functionDeclarations"] as List<Map<String, Any?>>
        val names = decls.map { it["name"].toString() }.toSet()

        assertEquals(26, names.size)
        assertTrue("toggle_watch_setting" in names)
        assertTrue("set_watch_brightness" in names)
        assertTrue("switch_watch_face" in names)
        assertTrue("get_watch_telemetry" in names)
        assertTrue("set_reminder_schedule" in names)
        assertTrue("set_watch_alarm" in names)
        assertTrue("find_phone" in names)
        assertTrue("find_watch" in names)
        assertTrue("sync_watch" in names)

        // Hard safety exclusions
        WatchVoiceActions.FORBIDDEN_TOOL_NAMES.forEach { forbidden ->
            assertFalse("Forbidden tool $forbidden leaked into TOOLS_JSON", forbidden in names)
            assertNull(WatchVoiceActions.parseFunctionCall(forbidden, emptyMap()))
        }
    }

    @Test
    fun parseFunctionCallHandlesAllSafeActionsAndClampsValues() {
        val dnd = WatchVoiceActions.parseFunctionCall(
            "toggle_watch_setting",
            mapOf("setting" to "DND", "enabled" to true)
        )
        assertEquals(WatchVoiceAction.ToggleSetting(WatchVoiceSetting.DND, true), dnd)

        val bright = WatchVoiceActions.parseFunctionCall(
            "set_watch_brightness",
            mapOf("level_percent" to 250)
        )
        assertEquals(WatchVoiceAction.SetBrightness(100), bright)

        val dim = WatchVoiceActions.parseFunctionCall(
            "set_watch_brightness",
            mapOf("level_percent" to 0)
        )
        assertEquals(WatchVoiceAction.SetBrightness(10), dim)

        val face = WatchVoiceActions.parseFunctionCall(
            "switch_watch_face",
            mapOf("face_name" to "jarvis")
        )
        assertEquals(WatchVoiceAction.SwitchWatchFace("jarvis"), face)

        val tel = WatchVoiceActions.parseFunctionCall(
            "get_watch_telemetry",
            mapOf("metric" to "HEART_RATE")
        )
        assertEquals(WatchVoiceAction.GetTelemetry(TelemetryMetric.HEART_RATE), tel)

        val rem = WatchVoiceActions.parseFunctionCall(
            "set_reminder_schedule",
            mapOf("kind" to "DRINK_WATER", "enabled" to true, "interval_minutes" to 45)
        )
        assertEquals(WatchVoiceAction.SetReminderSchedule(ReminderKind.DRINK_WATER, true, 45), rem)

        val alarm = WatchVoiceActions.parseFunctionCall(
            "set_watch_alarm",
            mapOf("hour" to 14, "minute" to 24, "enabled" to true, "repeat_daily" to false)
        )
        assertEquals(WatchVoiceAction.SetWatchAlarm(14, 24, true, false, 0), alarm)

        assertTrue(WatchVoiceActions.parseFunctionCall("find_phone", emptyMap()) is WatchVoiceAction.FindPhone)
        assertTrue(WatchVoiceActions.parseFunctionCall("find_watch", emptyMap()) is WatchVoiceAction.FindWatch)
        assertTrue(WatchVoiceActions.parseFunctionCall("sync_watch", emptyMap()) is WatchVoiceAction.SyncWatch)
        assertNull(WatchVoiceActions.parseFunctionCall("unknown_op", emptyMap()))
    }

    @Test
    fun matchWatchFaceNameHandlesNormalizedAndSubstringNames() {
        val dials = listOf("local_1", "local_2", "j_a_r_v_i_s_1.iwf", "neko_peek_1.iwf", "wallpaper.z")
        assertEquals("j_a_r_v_i_s_1.iwf", WatchVoiceActions.matchWatchFaceName("Jarvis", dials))
        assertEquals("neko_peek_1.iwf", WatchVoiceActions.matchWatchFaceName("neko", dials))
        assertEquals("local_2", WatchVoiceActions.matchWatchFaceName("local_2", dials))
        assertEquals("wallpaper.z", WatchVoiceActions.matchWatchFaceName("wallpaper", dials))
        assertNull(WatchVoiceActions.matchWatchFaceName("nonexistent", dials))
    }

    @Test
    fun telemetryAndAlarmFormattingMatchExpectedOutput() {
        val info = WatchInfo(
            batteryPercent = 82,
            liveSteps = 0,
            liveCalories = 603,
            liveHeartRate = 74,
            liveSpo2 = 98,
            lastWeatherSummary = "Delhi: 11°C"
        )
        val calReply = WatchVoiceActions.formatTelemetryReply(TelemetryMetric.CALORIES, info, weightKg = 68)
        assertTrue(calReply.contains("Active: 0 kcal"))
        assertTrue(calReply.contains("603"))

        val allReply = WatchVoiceActions.formatTelemetryReply(TelemetryMetric.ALL, info, weightKg = 68)
        assertTrue(allReply.contains("Batt 82%"))
        assertTrue(allReply.contains("HR 74"))
        assertNotNull(WatchVoiceActions.formatTelemetryReply(TelemetryMetric.WEATHER, info))
        assertEquals("12:05 AM", WatchVoiceActions.formatAlarmTime(0, 5))
        assertEquals("2:24 PM", WatchVoiceActions.formatAlarmTime(14, 24))

        val snippet = WatchVoiceActions.buildContextSnippet(
            WatchVoiceContext(watchInfo = info, alarmSummaries = listOf("Slot 1: 4:44 PM"))
        )
        assertTrue(snippet.contains("Watch alarms: Slot 1: 4:44 PM"))
    }
}

package org.openxtend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openxtend.ai.ConversationMemory
import org.openxtend.ai.FreeWebSearch
import org.openxtend.ai.GeminiQuotaSaver
import org.openxtend.ai.GeminiTurnResult
import org.openxtend.ai.JarvisDefaults
import org.openxtend.ai.JarvisLanguage
import org.openxtend.ai.JarvisPersona
import org.openxtend.ai.JarvisWebhook
import org.openxtend.ai.PhoneAppTarget
import org.openxtend.ai.PhoneMediaCommand
import org.openxtend.ai.PhoneRingerMode
import org.openxtend.ai.SystemPanelTarget
import org.openxtend.ai.WatchVoiceAction
import org.openxtend.ai.WatchVoiceActions
import org.openxtend.ai.WatchVoiceContext
import org.openxtend.ai.WatchVoiceSetting
import org.openxtend.model.WatchInfo

class JarvisExtremeTest {

    @Test
    fun conversationMemoryEnforcesRollingWindowAndTtl() {
        val mem = ConversationMemory(maxTurns = 2, ttlMs = 10_000L)
        mem.addTurn("user", "u1", nowMs = 1000L)
        mem.addTurn("model", "m1", nowMs = 1100L)
        mem.addTurn("user", "u2", nowMs = 1200L)
        mem.addTurn("model", "m2", nowMs = 1300L)
        mem.addTurn("user", "u3", nowMs = 1400L)
        mem.addTurn("model", "m3", nowMs = 1500L)

        val snap = mem.snapshot(nowMs = 2000L)
        assertEquals(4, snap.size)
        assertEquals("u2", snap.first().text)
        assertEquals("m3", snap.last().text)

        // Expires cleanly after TTL
        assertTrue(mem.snapshot(nowMs = 15_000L).isEmpty())
    }

    @Test
    fun fastPathActionsMatchWithoutApiCalls() {
        assertEquals(
            WatchVoiceAction.ToggleSetting(WatchVoiceSetting.DND, true),
            GeminiQuotaSaver.tryMatchFastAction("Turn on DND!")
        )
        assertEquals(
            WatchVoiceAction.SetBrightness(35),
            GeminiQuotaSaver.tryMatchFastAction("set brightness to 35%")
        )
        assertEquals(
            WatchVoiceAction.ControlPhoneMedia(PhoneMediaCommand.PAUSE),
            GeminiQuotaSaver.tryMatchFastAction("pause music")
        )
        assertEquals(
            WatchVoiceAction.SetFlashlight(true),
            GeminiQuotaSaver.tryMatchFastAction("flashlight on")
        )
        assertEquals(
            WatchVoiceAction.GetPhoneBattery,
            GeminiQuotaSaver.tryMatchFastAction("phone battery?")
        )
        assertEquals(
            WatchVoiceAction.GetNotifications(5),
            GeminiQuotaSaver.tryMatchFastAction("any messages?")
        )
        assertEquals(
            WatchVoiceAction.ActivateMode("Sleep"),
            GeminiQuotaSaver.tryMatchFastAction("good night mode")
        )
        assertNull(GeminiQuotaSaver.tryMatchFastAction("Explain quantum entanglement simply"))
    }

    @Test
    fun liveWebQueryDetectionWorks() {
        assertTrue(GeminiQuotaSaver.looksLikeLiveWebQuery("latest cricket score"))
        assertTrue(GeminiQuotaSaver.looksLikeLiveWebQuery("who won the match yesterday"))
        assertFalse(GeminiQuotaSaver.looksLikeLiveWebQuery("set brightness to 50"))
    }

    @Test
    fun extremeToolsSchemaIncludes21ToolsAndBlocksForbidden() {
        val names = Regex(""""name"\s*:\s*"([^"]+)"""")
            .findAll(WatchVoiceActions.TOOLS_JSON)
            .map { it.groupValues[1] }
            .toList()
        assertEquals(26, names.size)
        assertTrue("web_search" in names)
        assertTrue("reply_last_notification" in names)
        assertTrue("set_ringer_mode" in names)
        assertTrue("open_system_panel" in names)
        assertTrue("get_calendar_events" in names)
        assertTrue("control_phone_media" in names)
        assertTrue("set_flashlight" in names)
        assertTrue("get_phone_battery" in names)
        assertTrue("set_phone_timer" in names)
        assertTrue("set_phone_alarm" in names)
        assertTrue("get_notifications" in names)
        assertTrue("open_phone_app" in names)
        assertTrue("save_note" in names)
        assertTrue("list_notes" in names)
        assertTrue("delete_note" in names)
        assertTrue("activate_mode" in names)
        assertTrue("trigger_webhook" in names)

        for (forbidden in WatchVoiceActions.FORBIDDEN_TOOL_NAMES) {
            assertFalse("Forbidden tool leaked: $forbidden", forbidden in names)
            assertNull(WatchVoiceActions.parseFunctionCall(forbidden, emptyMap()))
        }
    }

    @Test
    fun newPhoneMemoryModeAndWebhookParsersWork() {
        assertEquals(
            WatchVoiceAction.ControlPhoneMedia(PhoneMediaCommand.NEXT),
            WatchVoiceActions.parseFunctionCall("control_phone_media", mapOf("command" to "NEXT"))
        )
        assertEquals(
            WatchVoiceAction.SetFlashlight(false),
            WatchVoiceActions.parseFunctionCall("set_flashlight", mapOf("enabled" to false))
        )
        assertEquals(
            WatchVoiceAction.SetPhoneTimer(300, "Tea"),
            WatchVoiceActions.parseFunctionCall("set_phone_timer", mapOf("seconds" to 300, "label" to "Tea"))
        )
        assertEquals(
            WatchVoiceAction.OpenPhoneApp(PhoneAppTarget.MAPS),
            WatchVoiceActions.parseFunctionCall("open_phone_app", mapOf("app" to "MAPS"))
        )
        assertEquals(
            WatchVoiceAction.SaveNote("Parked at B2"),
            WatchVoiceActions.parseFunctionCall("save_note", mapOf("text" to "Parked at B2"))
        )
        assertEquals(
            WatchVoiceAction.ActivateMode("Gym"),
            WatchVoiceActions.parseFunctionCall("activate_mode", mapOf("name" to "Gym"))
        )
        assertEquals(
            WatchVoiceAction.TriggerWebhook("bedroom lights"),
            WatchVoiceActions.parseFunctionCall("trigger_webhook", mapOf("name" to "bedroom lights"))
        )
        assertEquals(
            WatchVoiceAction.WebSearch("live cricket score"),
            WatchVoiceActions.parseFunctionCall("web_search", mapOf("query" to "live cricket score"))
        )
        assertEquals(
            WatchVoiceAction.SetRingerMode(PhoneRingerMode.VIBRATE),
            WatchVoiceActions.parseFunctionCall("set_ringer_mode", mapOf("mode" to "VIBRATE"))
        )
        assertEquals(
            WatchVoiceAction.OpenSystemPanel(SystemPanelTarget.WIFI),
            WatchVoiceActions.parseFunctionCall("open_system_panel", mapOf("panel" to "WIFI"))
        )
        assertEquals(
            WatchVoiceAction.ReplyLastNotification("On my way", "Mom"),
            WatchVoiceActions.parseFunctionCall("reply_last_notification", mapOf("message" to "On my way", "sender" to "Mom"))
        )
        assertEquals(
            WatchVoiceAction.GetCalendarEvents(3),
            WatchVoiceActions.parseFunctionCall("get_calendar_events", mapOf("days_ahead" to 3))
        )
        assertEquals(
            WatchVoiceAction.SetRingerMode(PhoneRingerMode.SILENT),
            GeminiQuotaSaver.tryMatchFastAction("silent mode")
        )
        assertEquals(
            WatchVoiceAction.OpenSystemPanel(SystemPanelTarget.BLUETOOTH),
            GeminiQuotaSaver.tryMatchFastAction("open bluetooth")
        )
        assertTrue(GeminiQuotaSaver.SEARCH_MODEL_CANDIDATES.first().contains("2.5-flash"))
        assertTrue("gemini-3.5-flash-lite" in GeminiQuotaSaver.MODEL_CANDIDATES)

        val rss = """<rss><channel><item><title><![CDATA[India vs Australia &amp; Live Score]]></title></item><item><title>Second Headline</title></item></channel></rss>"""
        val headlines = FreeWebSearch.parseRssHeadlines(rss, maxItems = 2)
        assertEquals(listOf("India vs Australia & Live Score", "Second Headline"), headlines)

        val ddg = """{"AbstractText":"Cricket is a bat-and-ball game."}"""
        assertEquals("Cricket is a bat-and-ball game.", FreeWebSearch.parseDuckDuckGoSnippet(ddg))
    }

    @Test
    fun multiActionTurnAndModesAndWebhooksWork() {
        val batch = GeminiTurnResult.ActionCall(
            listOf(
                WatchVoiceAction.ToggleSetting(WatchVoiceSetting.DND, true),
                WatchVoiceAction.SetBrightness(15)
            )
        )
        assertEquals(2, batch.actions.size)
        assertTrue(batch.action is WatchVoiceAction.ToggleSetting)

        assertNotNull(JarvisDefaults.matchMode("good night", JarvisDefaults.DEFAULT_MODES))
        assertEquals("Focus", JarvisDefaults.matchMode("study", JarvisDefaults.DEFAULT_MODES)?.name)
        assertEquals("Gym", JarvisDefaults.matchMode("workout mode", JarvisDefaults.DEFAULT_MODES)?.name)

        assertTrue(JarvisDefaults.isValidWebhookUrl("https://ntfy.sh/test"))
        assertTrue(JarvisDefaults.isValidWebhookUrl("http://192.168.1.10:8123/api/webhook/abc"))
        assertFalse(JarvisDefaults.isValidWebhookUrl("ftp://example.com"))
        assertFalse(JarvisDefaults.isValidWebhookUrl("javascript:alert(1)"))

        val hooks = listOf(JarvisWebhook(name = "Bedroom Lights", url = "https://example.com/lights"))
        assertEquals("Bedroom Lights", JarvisDefaults.matchWebhook("lights", hooks)?.name)
    }

    @Test
    fun personaAndRichContextFormatCleanly() {
        val ctx = WatchVoiceContext(
            watchInfo = WatchInfo(batteryPercent = 80, liveSteps = 5000, liveHeartRate = 72),
            userName = "Vivek",
            persona = JarvisPersona.JARVIS,
            language = JarvisLanguage.HINGLISH,
            maxWords = 25,
            healthTrendSummary = "avgSteps=6500, avgSleep=7h10m",
            memoryNotes = listOf("1) Parked at B2"),
            availableModes = listOf("Sleep", "Gym"),
            availableWebhooks = listOf("Lights")
        )
        val persona = WatchVoiceActions.buildPersonaInstruction(ctx)
        assertTrue(persona.contains("Vivek"))
        assertTrue(persona.contains("Hinglish"))
        assertTrue(persona.contains("25 words"))

        val snippet = WatchVoiceActions.buildContextSnippet(ctx)
        assertTrue(snippet.contains("avgSteps=6500"))
        assertTrue(snippet.contains("Parked at B2"))
        assertTrue(snippet.contains("Modes: Sleep, Gym"))
        assertTrue(snippet.contains("Webhooks: Lights"))
    }
}

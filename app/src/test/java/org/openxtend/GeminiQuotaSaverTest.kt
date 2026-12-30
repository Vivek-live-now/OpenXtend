package org.openxtend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openxtend.ai.GeminiQuotaSaver
import org.openxtend.model.WatchInfo

class GeminiQuotaSaverTest {

    @Test
    fun flashLiteModelsComeFirst() {
        assertTrue(GeminiQuotaSaver.MODEL_CANDIDATES.first().contains("flash-lite"))
    }

    @Test
    fun cooldownHandles404And429AndAuthFastFail() {
        assertTrue(GeminiQuotaSaver.isNonRetryableAuthError(401))
        assertTrue(GeminiQuotaSaver.isNonRetryableAuthError(403))
        assertFalse(GeminiQuotaSaver.isNonRetryableAuthError(429))

        assertEquals(24L * 60 * 60 * 1000, GeminiQuotaSaver.extractRetryCooldownMs(404, "not found"))
        assertEquals(
            2L * 60 * 60 * 1000,
            GeminiQuotaSaver.extractRetryCooldownMs(429, "Quota exceeded for GenerateRequestsPerDay")
        )
        assertEquals(
            45_000L,
            GeminiQuotaSaver.extractRetryCooldownMs(429, """{"retryDelay": "45s"}""")
        )
        assertEquals(60_000L, GeminiQuotaSaver.extractRetryCooldownMs(429, "RESOURCE_EXHAUSTED"))
        assertEquals(0L, GeminiQuotaSaver.extractRetryCooldownMs(400, "bad request"))
    }

    @Test
    fun shouldSkipTooShortAndSilentClipsButAllowSpeech() {
        // 0.1s at 16kHz = 1600 samples = 3200 bytes (matches brief accidental trigger)
        val shortClip = ByteArray(3200)
        assertEquals(
            GeminiQuotaSaver.AudioSkipReason.TOO_SHORT,
            GeminiQuotaSaver.shouldSkipAudio(shortClip, 16000)
        )

        // 1.0s silence
        val silentClip = ByteArray(32000)
        assertEquals(
            GeminiQuotaSaver.AudioSkipReason.SILENT,
            GeminiQuotaSaver.shouldSkipAudio(silentClip, 16000)
        )

        // 1.0s with peak 2000
        val speechClip = ByteArray(32000)
        speechClip[1000] = 0xD0.toByte()
        speechClip[1001] = 0x07
        assertNull(GeminiQuotaSaver.shouldSkipAudio(speechClip, 16000))
    }

    @Test
    fun localAnswersHandleSimpleWatchQueries() {
        val watch = WatchInfo(
            batteryPercent = 82,
            isCharging = false,
            liveSteps = 4321,
            liveCalories = 210,
            liveHeartRate = 76,
            liveSpo2 = 98,
            lastWeatherSummary = "Delhi: 24C"
        )
        assertNotNull(GeminiQuotaSaver.tryAnswerLocally("What time is it?", watch))
        assertNotNull(GeminiQuotaSaver.tryAnswerLocally("what is the date today?", watch))
        assertEquals("Watch battery is 82%.", GeminiQuotaSaver.tryAnswerLocally("battery?", watch))
        assertEquals("Steps today: 4321.", GeminiQuotaSaver.tryAnswerLocally("my steps", watch))
        assertEquals("Weather: Delhi: 24C.", GeminiQuotaSaver.tryAnswerLocally("weather", watch))
        assertNull(GeminiQuotaSaver.tryAnswerLocally("Tell me a science fact about Mars", watch))
    }

    @Test
    fun cacheabilityAndPtDayKeyBehaveProperly() {
        assertFalse(GeminiQuotaSaver.isCacheablePrompt("What time is it?"))
        assertFalse(GeminiQuotaSaver.isCacheablePrompt("Tell me today's weather"))
        assertTrue(GeminiQuotaSaver.isCacheablePrompt("Give me a workout quote"))

        // 2026-12-30T06:00:00Z == 2026-12-29 22:00 PST
        val day = GeminiQuotaSaver.ptDayKey(1798610400000L)
        assertEquals("2026-12-29", day)
    }
}

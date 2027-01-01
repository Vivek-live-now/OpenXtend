package org.openxtend.ai

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

enum class JarvisPersona(val label: String, val instruction: String) {
    TACTICAL("Tactical", "Tone: ultra-concise, sharp, military-tactical."),
    JARVIS("JARVIS", "Tone: calm, witty, loyal Tony-Stark JARVIS style. Be crisp and smart."),
    FRIENDLY("Friendly", "Tone: warm, encouraging, conversational."),
    COACH("Coach", "Tone: energetic fitness & discipline coach pushing healthy habits."),
    HINGLISH("Hinglish", "Reply naturally in Hinglish (Hindi written in Roman script, mixed with simple English)."),
    CUSTOM("Custom", "")
}

enum class JarvisLanguage(val label: String, val instruction: String) {
    ENGLISH("English", "Reply in English."),
    HINGLISH("Hinglish", "Reply in Hinglish (Roman Hindi + English)."),
    HINDI("Hindi", "Reply in simple Hindi (Devanagari)."),
    AUTO("Auto", "Match the user's spoken language.")
}

data class JarvisNote(
    val id: String = UUID.randomUUID().toString().take(8),
    val text: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class JarvisWebhook(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val url: String,
    val method: String = "POST", // GET or POST
    val bodyJson: String = "",
    val bearerToken: String = ""
)

data class JarvisMode(
    val name: String,
    val dnd: Boolean? = null,
    val raiseToWake: Boolean? = null,
    val musicControl: Boolean? = null,
    val continuousHr: Boolean? = null,
    val brightnessPercent: Int? = null,
    val alarmHour: Int? = null,
    val alarmMinute: Int? = null,
    val webhookName: String = ""
)

data class JarvisConfig(
    val userName: String = "",
    val persona: JarvisPersona = JarvisPersona.JARVIS,
    val customPersonaPrompt: String = "",
    val language: JarvisLanguage = JarvisLanguage.ENGLISH,
    val maxWords: Int = 35,
    val multiTurnEnabled: Boolean = true,
    val searchGroundingEnabled: Boolean = false,
    val offlineFastPathEnabled: Boolean = true,
    val includeHealthTrend: Boolean = true,
    val includeNotifications: Boolean = true
)

data class ConversationTurn(
    val role: String, // "user" or "model"
    val text: String,
    val timestampMs: Long
)

/**
 * Pure-Kotlin rolling multi-turn conversation buffer with TTL auto-reset.
 */
class ConversationMemory(
    private val maxTurns: Int = 6,
    private val ttlMs: Long = 3L * 60 * 1000 // 3 minutes
) {
    private val turns = mutableListOf<ConversationTurn>()

    @Synchronized
    fun snapshot(nowMs: Long = System.currentTimeMillis()): List<ConversationTurn> {
        pruneLocked(nowMs)
        return turns.toList()
    }

    @Synchronized
    fun addTurn(role: String, text: String, nowMs: Long = System.currentTimeMillis()) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        pruneLocked(nowMs)
        turns.add(ConversationTurn(role, clean.take(400), nowMs))
        val maxMessages = maxTurns * 2
        while (turns.size > maxMessages) {
            turns.removeAt(0)
        }
    }

    @Synchronized
    fun clear() {
        turns.clear()
    }

    private fun pruneLocked(nowMs: Long) {
        if (turns.isEmpty()) return
        val last = turns.last().timestampMs
        if (nowMs - last > ttlMs) {
            turns.clear()
        }
    }
}

object JarvisDefaults {
    val DEFAULT_MODES: List<JarvisMode> = listOf(
        JarvisMode(
            name = "Sleep",
            dnd = true,
            raiseToWake = false,
            brightnessPercent = 15,
            continuousHr = true
        ),
        JarvisMode(
            name = "Focus",
            dnd = true,
            raiseToWake = true,
            brightnessPercent = 40
        ),
        JarvisMode(
            name = "Gym",
            dnd = false,
            raiseToWake = true,
            musicControl = true,
            continuousHr = true,
            brightnessPercent = 80
        ),
        JarvisMode(
            name = "Morning",
            dnd = false,
            raiseToWake = true,
            musicControl = true,
            brightnessPercent = 65
        )
    )

    fun isValidWebhookUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim().lowercase(Locale.US)
        return trimmed.startsWith("https://") || trimmed.startsWith("http://")
    }

    fun matchMode(query: String, modes: List<JarvisMode>): JarvisMode? {
        val q = query.trim().lowercase(Locale.US)
            .removeSuffix("mode").trim()
        if (q.isEmpty()) return null
        modes.firstOrNull { it.name.lowercase(Locale.US) == q }?.let { return it }
        modes.firstOrNull {
            val n = it.name.lowercase(Locale.US)
            n.contains(q) || q.contains(n)
        }?.let { return it }
        // Friendly aliases
        return when {
            q in setOf("night", "good night", "bed", "bedtime") -> modes.firstOrNull { it.name.equals("Sleep", true) }
            q in setOf("work", "study", "deep work") -> modes.firstOrNull { it.name.equals("Focus", true) }
            q in setOf("workout", "run", "training", "exercise") -> modes.firstOrNull { it.name.equals("Gym", true) }
            q in setOf("wake", "good morning", "day") -> modes.firstOrNull { it.name.equals("Morning", true) }
            else -> null
        }
    }

    fun matchWebhook(query: String, webhooks: List<JarvisWebhook>): JarvisWebhook? {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) return null
        webhooks.firstOrNull { it.name.lowercase(Locale.US) == q }?.let { return it }
        return webhooks.firstOrNull {
            val n = it.name.lowercase(Locale.US)
            n.contains(q) || q.contains(n)
        }
    }
}

class JarvisStore(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    fun loadConfig(): JarvisConfig {
        val personaName = prefs.getString(KEY_PERSONA, JarvisPersona.JARVIS.name)
        val persona = JarvisPersona.entries.firstOrNull { it.name == personaName } ?: JarvisPersona.JARVIS
        val langName = prefs.getString(KEY_LANGUAGE, JarvisLanguage.ENGLISH.name)
        val language = JarvisLanguage.entries.firstOrNull { it.name == langName } ?: JarvisLanguage.ENGLISH
        return JarvisConfig(
            userName = prefs.getString(KEY_USER_NAME, "").orEmpty(),
            persona = persona,
            customPersonaPrompt = prefs.getString(KEY_CUSTOM_PERSONA, "").orEmpty(),
            language = language,
            maxWords = prefs.getInt(KEY_MAX_WORDS, 35).coerceIn(15, 80),
            multiTurnEnabled = prefs.getBoolean(KEY_MULTI_TURN, true),
            searchGroundingEnabled = prefs.getBoolean(KEY_SEARCH_GROUNDING, false),
            offlineFastPathEnabled = prefs.getBoolean(KEY_OFFLINE_FAST_PATH, true),
            includeHealthTrend = prefs.getBoolean(KEY_INCLUDE_HEALTH_TREND, true),
            includeNotifications = prefs.getBoolean(KEY_INCLUDE_NOTIFS, true)
        )
    }

    fun saveConfig(cfg: JarvisConfig) {
        prefs.edit()
            .putString(KEY_USER_NAME, cfg.userName.trim().take(40))
            .putString(KEY_PERSONA, cfg.persona.name)
            .putString(KEY_CUSTOM_PERSONA, cfg.customPersonaPrompt.trim().take(240))
            .putString(KEY_LANGUAGE, cfg.language.name)
            .putInt(KEY_MAX_WORDS, cfg.maxWords.coerceIn(15, 80))
            .putBoolean(KEY_MULTI_TURN, cfg.multiTurnEnabled)
            .putBoolean(KEY_SEARCH_GROUNDING, cfg.searchGroundingEnabled)
            .putBoolean(KEY_OFFLINE_FAST_PATH, cfg.offlineFastPathEnabled)
            .putBoolean(KEY_INCLUDE_HEALTH_TREND, cfg.includeHealthTrend)
            .putBoolean(KEY_INCLUDE_NOTIFS, cfg.includeNotifications)
            .apply()
    }

    fun loadNotes(): List<JarvisNote> = runCatching {
        val raw = prefs.getString(KEY_NOTES_JSON, "[]") ?: "[]"
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val text = o.optString("text", "").trim()
                if (text.isNotEmpty()) {
                    add(
                        JarvisNote(
                            id = o.optString("id", UUID.randomUUID().toString().take(8)),
                            text = text,
                            createdAtMs = o.optLong("createdAtMs", 0L)
                        )
                    )
                }
            }
        }
    }.getOrDefault(emptyList())

    fun saveNotes(notes: List<JarvisNote>) {
        val arr = JSONArray()
        for (n in notes.take(MAX_NOTES)) {
            arr.put(
                JSONObject()
                    .put("id", n.id)
                    .put("text", n.text.trim().take(240))
                    .put("createdAtMs", n.createdAtMs)
            )
        }
        prefs.edit().putString(KEY_NOTES_JSON, arr.toString()).apply()
    }

    fun addNote(text: String): JarvisNote? {
        val clean = text.trim().take(240)
        if (clean.isEmpty()) return null
        val note = JarvisNote(text = clean)
        val updated = (listOf(note) + loadNotes()).take(MAX_NOTES)
        saveNotes(updated)
        return note
    }

    fun deleteNoteByQueryOrIndex(queryOrIndex: String): JarvisNote? {
        val notes = loadNotes()
        if (notes.isEmpty()) return null
        val q = queryOrIndex.trim()
        val idx = q.toIntOrNull()?.minus(1)
        val target = when {
            idx != null && idx in notes.indices -> notes[idx]
            q.isNotEmpty() -> notes.firstOrNull { it.text.contains(q, ignoreCase = true) || it.id == q }
            else -> notes.firstOrNull()
        } ?: return null
        saveNotes(notes.filterNot { it.id == target.id })
        return target
    }

    fun loadWebhooks(): List<JarvisWebhook> = runCatching {
        val raw = prefs.getString(KEY_WEBHOOKS_JSON, "[]") ?: "[]"
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name", "").trim()
                val url = o.optString("url", "").trim()
                if (name.isNotEmpty() && JarvisDefaults.isValidWebhookUrl(url)) {
                    add(
                        JarvisWebhook(
                            id = o.optString("id", UUID.randomUUID().toString().take(8)),
                            name = name,
                            url = url,
                            method = o.optString("method", "POST").uppercase(Locale.US).let { if (it == "GET") "GET" else "POST" },
                            bodyJson = o.optString("bodyJson", ""),
                            bearerToken = o.optString("bearerToken", "")
                        )
                    )
                }
            }
        }
    }.getOrDefault(emptyList())

    fun saveWebhooks(hooks: List<JarvisWebhook>) {
        val arr = JSONArray()
        for (h in hooks.take(MAX_WEBHOOKS)) {
            if (h.name.isBlank() || !JarvisDefaults.isValidWebhookUrl(h.url)) continue
            arr.put(
                JSONObject()
                    .put("id", h.id)
                    .put("name", h.name.trim().take(40))
                    .put("url", h.url.trim())
                    .put("method", if (h.method.equals("GET", true)) "GET" else "POST")
                    .put("bodyJson", h.bodyJson)
                    .put("bearerToken", h.bearerToken)
            )
        }
        prefs.edit().putString(KEY_WEBHOOKS_JSON, arr.toString()).apply()
    }

    fun loadModes(): List<JarvisMode> {
        val raw = prefs.getString(KEY_MODES_JSON, null) ?: return JarvisDefaults.DEFAULT_MODES
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name", "").trim()
                    if (name.isEmpty()) continue
                    add(
                        JarvisMode(
                            name = name,
                            dnd = if (o.has("dnd")) o.optBoolean("dnd") else null,
                            raiseToWake = if (o.has("raiseToWake")) o.optBoolean("raiseToWake") else null,
                            musicControl = if (o.has("musicControl")) o.optBoolean("musicControl") else null,
                            continuousHr = if (o.has("continuousHr")) o.optBoolean("continuousHr") else null,
                            brightnessPercent = if (o.has("brightnessPercent")) o.optInt("brightnessPercent").coerceIn(10, 100) else null,
                            alarmHour = if (o.has("alarmHour")) o.optInt("alarmHour").coerceIn(0, 23) else null,
                            alarmMinute = if (o.has("alarmMinute")) o.optInt("alarmMinute").coerceIn(0, 59) else null,
                            webhookName = o.optString("webhookName", "")
                        )
                    )
                }
            }.ifEmpty { JarvisDefaults.DEFAULT_MODES }
        }.getOrDefault(JarvisDefaults.DEFAULT_MODES)
    }

    fun saveModes(modes: List<JarvisMode>) {
        val arr = JSONArray()
        for (m in modes.take(MAX_MODES)) {
            if (m.name.isBlank()) continue
            val o = JSONObject().put("name", m.name.trim().take(24))
            m.dnd?.let { o.put("dnd", it) }
            m.raiseToWake?.let { o.put("raiseToWake", it) }
            m.musicControl?.let { o.put("musicControl", it) }
            m.continuousHr?.let { o.put("continuousHr", it) }
            m.brightnessPercent?.let { o.put("brightnessPercent", it.coerceIn(10, 100)) }
            m.alarmHour?.let { o.put("alarmHour", it.coerceIn(0, 23)) }
            m.alarmMinute?.let { o.put("alarmMinute", it.coerceIn(0, 59)) }
            if (m.webhookName.isNotBlank()) o.put("webhookName", m.webhookName.trim())
            arr.put(o)
        }
        prefs.edit().putString(KEY_MODES_JSON, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "openxtend_jarvis_prefs"
        private const val MAX_NOTES = 40
        private const val MAX_WEBHOOKS = 20
        private const val MAX_MODES = 16

        private const val KEY_USER_NAME = "jarvis_user_name"
        private const val KEY_PERSONA = "jarvis_persona"
        private const val KEY_CUSTOM_PERSONA = "jarvis_custom_persona"
        private const val KEY_LANGUAGE = "jarvis_language"
        private const val KEY_MAX_WORDS = "jarvis_max_words"
        private const val KEY_MULTI_TURN = "jarvis_multi_turn"
        private const val KEY_SEARCH_GROUNDING = "jarvis_search_grounding"
        private const val KEY_OFFLINE_FAST_PATH = "jarvis_offline_fast_path"
        private const val KEY_INCLUDE_HEALTH_TREND = "jarvis_include_health_trend"
        private const val KEY_INCLUDE_NOTIFS = "jarvis_include_notifs"
        private const val KEY_NOTES_JSON = "jarvis_notes_json"
        private const val KEY_WEBHOOKS_JSON = "jarvis_webhooks_json"
        private const val KEY_MODES_JSON = "jarvis_modes_json"

        /**
         * Shared process-wide multi-turn memory so voice & text prompts continue the same thread.
         */
        val conversationMemory = ConversationMemory(maxTurns = 6, ttlMs = 3L * 60 * 1000)
    }
}

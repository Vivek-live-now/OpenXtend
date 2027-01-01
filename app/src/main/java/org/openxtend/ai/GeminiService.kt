package org.openxtend.ai

import android.content.Context
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.openxtend.model.WatchInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.TimeUnit

class GeminiService(private val context: Context) {

    companion object {
        private const val TAG = "GeminiService"
        private const val PREFS_NAME = "openxtend_gemini_prefs"
        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_QUOTA_DAY = "quota_day_pt"
        private const val KEY_CALLS_TODAY = "quota_calls_today"
        private const val KEY_SAVED_TODAY = "quota_saved_today"
        private const val KEY_LAST_MODEL = "quota_last_model"
        private const val KEY_COOLDOWN_PREFIX = "model_cooldown_"

        private const val TEXT_CACHE_TTL_MS = 10L * 60 * 1000 // 10 minutes
        private const val AUDIO_CACHE_TTL_MS = 30L * 60 * 1000 // 30 minutes
        private const val MAX_CACHE_ENTRIES = 20

        private data class CacheEntry(val reply: String, val storedAtMs: Long)

        private val textCache = object : LinkedHashMap<String, CacheEntry>(MAX_CACHE_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean {
                return size > MAX_CACHE_ENTRIES
            }
        }
        private val audioCache = object : LinkedHashMap<String, CacheEntry>(MAX_CACHE_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean {
                return size > MAX_CACHE_ENTRIES
            }
        }
    }

    private data class HttpModelResult(
        val text: String? = null,
        val turn: GeminiTurnResult? = null,
        val httpCode: Int = 0,
        val errorMessage: String = "",
        val errorBody: String = ""
    )

    @Volatile
    var lastCallSourceNote: String = ""
        private set

    private val jarvisStore = JarvisStore(context)

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    fun getApiKey(): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_API_KEY, "") ?: ""
    }

    fun saveApiKey(apiKey: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_API_KEY, apiKey.trim()).apply()
    }

    fun recordSavedCall(reason: String = "") {
        val prefs = prefsForToday()
        val saved = prefs.getInt(KEY_SAVED_TODAY, 0) + 1
        prefs.edit().putInt(KEY_SAVED_TODAY, saved).apply()
        if (reason.isNotBlank()) {
            lastCallSourceNote = reason
        }
    }

    fun getQuotaStatusSummary(): String {
        val prefs = prefsForToday()
        val calls = prefs.getInt(KEY_CALLS_TODAY, 0)
        val saved = prefs.getInt(KEY_SAVED_TODAY, 0)
        val lastModel = prefs.getString(KEY_LAST_MODEL, "") ?: ""
        val cooling = GeminiQuotaSaver.MODEL_CANDIDATES.count { isModelCoolingDown(prefs, it) }
        return buildString {
            append("Quota saver (PT): $calls calls • $saved saved")
            if (lastModel.isNotBlank()) append(" • $lastModel")
            if (cooling > 0) append(" • $cooling cooling")
        }
    }

    fun resetConversation() {
        JarvisStore.conversationMemory.clear()
    }

    /**
     * Ask Gemini a text prompt with local instant answers, offline fast-path actions,
     * multi-turn memory, persona/language, multi-tool batching, and optional Search grounding.
     */
    suspend fun askGemini(
        prompt: String,
        watchInfo: WatchInfo? = null
    ): Result<String> {
        val cfg = jarvisStore.loadConfig()
        val ctx = WatchVoiceContext(
            watchInfo = watchInfo,
            userName = cfg.userName,
            persona = cfg.persona,
            customPersonaPrompt = cfg.customPersonaPrompt,
            language = cfg.language,
            maxWords = cfg.maxWords,
            enableWatchTools = false
        )
        return askGeminiWithTools(prompt, ctx).map { turn ->
            when (turn) {
                is GeminiTurnResult.TextReply -> turn.text
                is GeminiTurnResult.ActionCall -> turn.spokenTranscript.ifBlank { "Action requested: ${turn.actions.size}" }
            }
        }
    }

    suspend fun askGeminiWithTools(
        prompt: String,
        watchContext: WatchVoiceContext? = null
    ): Result<GeminiTurnResult> = withContext(Dispatchers.IO) {
        val cfg = jarvisStore.loadConfig()
        val useTools = watchContext?.enableWatchTools == true

        // 1. Offline instant answer fast-path (0 API calls)
        GeminiQuotaSaver.tryAnswerLocally(prompt, watchContext?.watchInfo)?.let { localReply ->
            recordSavedCall("Local answer — 0 API calls")
            return@withContext Result.success(GeminiTurnResult.TextReply(localReply))
        }

        // 2. Offline instant action fast-path (0 API calls, <10 ms)
        if (useTools && cfg.offlineFastPathEnabled) {
            GeminiQuotaSaver.tryMatchFastAction(prompt)?.let { fastAction ->
                recordSavedCall("Fast-path — 0 API calls")
                return@withContext Result.success(GeminiTurnResult.ActionCall(fastAction))
            }
        }

        val cacheable = !useTools && !cfg.multiTurnEnabled && !cfg.searchGroundingEnabled && GeminiQuotaSaver.isCacheablePrompt(prompt)
        val cacheKey = GeminiQuotaSaver.normalizePromptKey(prompt)
        if (cacheable) {
            getCachedReply(textCache, cacheKey, TEXT_CACHE_TTL_MS)?.let { cached ->
                recordSavedCall("Cached reply — 0 API calls")
                return@withContext Result.success(GeminiTurnResult.TextReply(cached))
            }
        }

        val apiKey = getApiKey()
        if (apiKey.isBlank()) {
            return@withContext Result.failure(Exception("Gemini API key is not configured."))
        }
        if (apiKey.startsWith("gen-lang-client", ignoreCase = true)) {
            return@withContext Result.failure(
                Exception("'$apiKey' is a Google Cloud Project ID, NOT an API key!\n\nPlease open https://aistudio.google.com/apikey and copy your Gemini API key.")
            )
        }

        val history = if (cfg.multiTurnEnabled) JarvisStore.conversationMemory.snapshot() else emptyList()
        val wantsSearchDirect = cfg.searchGroundingEnabled && GeminiQuotaSaver.looksLikeLiveWebQuery(prompt)

        val result = if (wantsSearchDirect) {
            askWebSearch(prompt, watchContext).map { GeminiTurnResult.TextReply(it, grounded = true) }
        } else {
            runWithFallbackTurn(apiKey) { model ->
                queryModelText(model, apiKey, prompt, watchContext, includeTools = useTools, useSearchGrounding = false, history = history)
            }
        }

        val turn = result.getOrNull()
        if (turn != null && cfg.multiTurnEnabled) {
            JarvisStore.conversationMemory.addTurn("user", prompt)
            when (turn) {
                is GeminiTurnResult.TextReply -> JarvisStore.conversationMemory.addTurn("model", turn.text)
                is GeminiTurnResult.ActionCall -> {
                    val summary = turn.spokenTranscript.ifBlank { "Executed ${turn.actions.size} action(s)." }
                    JarvisStore.conversationMemory.addTurn("model", summary)
                }
            }
        }
        if (turn is GeminiTurnResult.TextReply && cacheable) {
            putCachedReply(textCache, cacheKey, turn.text)
        }
        result
    }

    /**
     * Process audio recorded from the smartwatch's built-in microphone directly with Gemini multimodal.
     */
    suspend fun askGeminiAudio(
        audioBytes: ByteArray,
        mimeType: String = "audio/wav"
    ): Result<String> {
        return askGeminiAudioWithTools(audioBytes, mimeType, watchContext = null).map { turn ->
            when (turn) {
                is GeminiTurnResult.TextReply -> turn.text
                is GeminiTurnResult.ActionCall -> turn.spokenTranscript.ifBlank { "Action requested: ${turn.actions.size}" }
            }
        }
    }

    suspend fun askGeminiAudioWithTools(
        audioBytes: ByteArray,
        mimeType: String = "audio/wav",
        watchContext: WatchVoiceContext? = null
    ): Result<GeminiTurnResult> = withContext(Dispatchers.IO) {
        val cfg = jarvisStore.loadConfig()
        val useTools = watchContext?.enableWatchTools == true
        val audioHash = GeminiQuotaSaver.sha256Hex(audioBytes)
        if (!useTools && !cfg.multiTurnEnabled) {
            getCachedReply(audioCache, audioHash, AUDIO_CACHE_TTL_MS)?.let { cached ->
                recordSavedCall("Cached audio reply — 0 API calls")
                return@withContext Result.success(GeminiTurnResult.TextReply(cached))
            }
        }

        val apiKey = getApiKey()
        if (apiKey.isBlank()) {
            return@withContext Result.failure(Exception("Gemini API key is not configured."))
        }
        if (apiKey.startsWith("gen-lang-client", ignoreCase = true)) {
            return@withContext Result.failure(
                Exception("'$apiKey' is a Google Cloud Project ID, NOT an API key!\n\nPlease open https://aistudio.google.com/apikey and copy your Gemini API key.")
            )
        }

        val base64Audio = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
        val nowText = currentLocalDateTime()
        val ctxSnippet = WatchVoiceActions.buildContextSnippet(watchContext)
        val personaInstruction = WatchVoiceActions.buildPersonaInstruction(watchContext)
        val toolHint = if (useTools) {
            val searchHint = if (cfg.searchGroundingEnabled) {
                "For ANY real-time/live web info (news, cricket/sports scores, stock prices, latest events, even in Hindi/Hinglish), call web_search(query). "
            } else ""
            "If the user requests one or more watch, phone, reply, calendar, note, mode, or smart-home actions (you may call MULTIPLE functions in one turn), call the matching function(s) directly. $searchHint"
        } else ""
        val promptInstruction =
            "The user spoke into their smartwatch microphone. Current local date and time: $nowText. $ctxSnippet$toolHint" +
            "Otherwise, transcribe their question on one line starting with 'Heard: ', then on the next line answer it. $personaInstruction " +
            "Use the current local date and time above if asked about time or date."

        val history = if (cfg.multiTurnEnabled) JarvisStore.conversationMemory.snapshot() else emptyList()
        val result = runWithFallbackTurn(apiKey) { model ->
            queryModelAudio(model, apiKey, base64Audio, mimeType, promptInstruction, includeTools = useTools, history = history)
        }
        val turn = result.getOrNull()

        // Fallback safety net: if user enabled Search grounding & Gemini apologized about missing live data,
        // automatically run grounded web_search on the transcribed question!
        val finalResult = if (
            cfg.searchGroundingEnabled &&
            turn is GeminiTurnResult.TextReply &&
            (GeminiQuotaSaver.looksLikeLiveWebQuery(turn.text) ||
                turn.text.contains("don't possess", true) ||
                turn.text.contains("don't have access", true) ||
                turn.text.contains("cannot access live", true) ||
                turn.text.contains("real-time", true))
        ) {
            val heard = turn.text.lineSequence().firstOrNull { it.startsWith("Heard:", true) }?.substringAfter(":")?.trim().orEmpty()
            if (heard.isNotBlank()) {
                askWebSearch(heard, watchContext).fold(
                    onSuccess = { webAns ->
                        Result.success(GeminiTurnResult.TextReply("Heard: $heard\n$webAns", grounded = true))
                    },
                    onFailure = { result }
                )
            } else result
        } else result

        val finalTurn = finalResult.getOrNull()
        if (finalTurn != null && cfg.multiTurnEnabled) {
            when (finalTurn) {
                is GeminiTurnResult.TextReply -> {
                    val heardLine = finalTurn.text.lineSequence().firstOrNull { it.startsWith("Heard:", true) }?.substringAfter(":")?.trim()
                    val answerText = finalTurn.text.lineSequence().filterNot { it.startsWith("Heard:", true) }.joinToString(" ").trim()
                    JarvisStore.conversationMemory.addTurn("user", heardLine?.ifBlank { "(voice message)" } ?: "(voice message)")
                    JarvisStore.conversationMemory.addTurn("model", answerText.ifBlank { finalTurn.text })
                }
                is GeminiTurnResult.ActionCall -> {
                    JarvisStore.conversationMemory.addTurn("user", finalTurn.spokenTranscript.ifBlank { "(voice command)" })
                    JarvisStore.conversationMemory.addTurn("model", "Executed ${finalTurn.actions.size} action(s).")
                }
            }
        }
        if (finalTurn is GeminiTurnResult.TextReply && !useTools && !cfg.multiTurnEnabled) {
            putCachedReply(audioCache, audioHash, finalTurn.text)
        }
        finalResult
    }

    /**
     * Dedicated live Google Search grounding call routed to Search-capable Flash models first.
     * Never silently drops `google_search` on HTTP 400 — tries the next candidate instead.
     */
    suspend fun askWebSearch(
        query: String,
        watchContext: WatchVoiceContext? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val cfg = jarvisStore.loadConfig()
        if (!cfg.searchGroundingEnabled) {
            return@withContext Result.failure(Exception("Enable Google Search Grounding in JARVIS settings first."))
        }
        val apiKey = getApiKey()
        if (apiKey.isBlank()) {
            return@withContext Result.failure(Exception("Gemini API key is not configured."))
        }
        val prefs = prefsForToday()
        val now = System.currentTimeMillis()
        val candidates = GeminiQuotaSaver.SEARCH_MODEL_CANDIDATES.filter {
            !isModelCoolingDown(prefs, "search_$it", now)
        }.ifEmpty {
            GeminiQuotaSaver.SEARCH_MODEL_CANDIDATES
        }
        val history = if (cfg.multiTurnEnabled) JarvisStore.conversationMemory.snapshot() else emptyList()
        var lastError: String = "Search grounding unavailable on current models/quota."
        for (model in candidates) {
            val res = queryModelText(
                modelName = model,
                apiKey = apiKey,
                prompt = query,
                watchContext = watchContext,
                includeTools = false,
                useSearchGrounding = true,
                history = history
            )
            val reply = (res.turn as? GeminiTurnResult.TextReply)?.text ?: res.text
            if (!reply.isNullOrBlank()) {
                recordApiCallSuccess(prefs, model)
                lastCallSourceNote = "$model • SEARCH"
                return@withContext Result.success(reply)
            }
            if (GeminiQuotaSaver.isNonRetryableAuthError(res.httpCode)) {
                return@withContext Result.failure(Exception(res.errorMessage.ifBlank { "Invalid Gemini API key (${res.httpCode})." }))
            }
            val cooldownMs = if (res.httpCode == 400) {
                24L * 60 * 60 * 1000
            } else {
                GeminiQuotaSaver.extractRetryCooldownMs(res.httpCode, res.errorBody)
            }
            if (cooldownMs > 0L) {
                prefs.edit().putLong(KEY_COOLDOWN_PREFIX + "search_$model", now + cooldownMs).apply()
            }
            lastError = res.errorMessage.ifBlank { "Search failed ($model HTTP ${res.httpCode})" }
        }
        // Fallback: free zero-quota DuckDuckGo + Google News RSS (no Gemini Search quota needed!)
        val liveSnippets = FreeWebSearch.searchLiveContext(query)
        if (liveSnippets.isNotBlank()) {
            val summarizePrompt =
                "Using ONLY these fresh web search results, answer '$query' in one crisp plain-text sentence (under ${cfg.maxWords} words, no markdown):\n$liveSnippets"
            val summary = runWithFallbackTurn(apiKey) { model ->
                queryModelText(
                    modelName = model,
                    apiKey = apiKey,
                    prompt = summarizePrompt,
                    watchContext = watchContext,
                    includeTools = false,
                    useSearchGrounding = false,
                    history = emptyList()
                )
            }
            summary.getOrNull()?.let { turn ->
                val text = (turn as? GeminiTurnResult.TextReply)?.text
                if (!text.isNullOrBlank()) {
                    lastCallSourceNote = "$lastCallSourceNote • WEB"
                    return@withContext Result.success(text)
                }
            }
            // Even if all Gemini chat models are cooling down, return top clean headline directly!
            lastCallSourceNote = "WEB RSS"
            return@withContext Result.success(liveSnippets.substringBefore(" | ").take(180))
        }

        val cleanErr = when {
            lastError.contains("429") || lastError.contains("quota", ignoreCase = true) ->
                "Search quota reached (HTTP 429) and no live web fallback matched."
            else -> lastError.take(140)
        }
        Result.failure(Exception(cleanErr))
    }

    private fun runWithFallbackTurn(
        apiKey: String,
        callFn: (model: String) -> HttpModelResult
    ): Result<GeminiTurnResult> {
        val prefs = prefsForToday()
        val now = System.currentTimeMillis()
        val activeCandidates = GeminiQuotaSaver.MODEL_CANDIDATES.filter {
            !isModelCoolingDown(prefs, it, now)
        }.ifEmpty {
            GeminiQuotaSaver.MODEL_CANDIDATES
        }

        var lastError: Exception? = null
        for (model in activeCandidates) {
            val res = callFn(model)
            val turn = res.turn ?: res.text?.let { GeminiTurnResult.TextReply(it) }
            if (turn != null) {
                recordApiCallSuccess(prefs, model)
                return Result.success(turn)
            }

            if (GeminiQuotaSaver.isNonRetryableAuthError(res.httpCode)) {
                return Result.failure(Exception(res.errorMessage.ifBlank { "Invalid Gemini API key (${res.httpCode})." }))
            }

            val cooldownMs = GeminiQuotaSaver.extractRetryCooldownMs(res.httpCode, res.errorBody)
            if (cooldownMs > 0L) {
                prefs.edit().putLong(KEY_COOLDOWN_PREFIX + model, now + cooldownMs).apply()
                Log.w(TAG, "Model $model HTTP ${res.httpCode} — cooling down for ${cooldownMs / 1000}s")
            } else {
                Log.w(TAG, "Model $model failed: ${res.errorMessage}, trying next candidate...")
            }
            lastError = Exception(res.errorMessage.ifBlank { "Gemini request failed ($model)." })
        }

        return Result.failure(lastError ?: Exception("All Gemini model candidates failed."))
    }

    private fun prefsForToday(): android.content.SharedPreferences {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = GeminiQuotaSaver.ptDayKey()
        if (prefs.getString(KEY_QUOTA_DAY, "") != today) {
            prefs.edit()
                .putString(KEY_QUOTA_DAY, today)
                .putInt(KEY_CALLS_TODAY, 0)
                .putInt(KEY_SAVED_TODAY, 0)
                .apply()
        }
        return prefs
    }

    private fun isModelCoolingDown(
        prefs: android.content.SharedPreferences,
        model: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        return prefs.getLong(KEY_COOLDOWN_PREFIX + model, 0L) > nowMs
    }

    private fun recordApiCallSuccess(prefs: android.content.SharedPreferences, model: String) {
        val calls = prefs.getInt(KEY_CALLS_TODAY, 0) + 1
        prefs.edit()
            .putInt(KEY_CALLS_TODAY, calls)
            .putString(KEY_LAST_MODEL, model)
            .remove(KEY_COOLDOWN_PREFIX + model)
            .apply()
        lastCallSourceNote = model
    }

    private fun getCachedReply(
        cache: LinkedHashMap<String, CacheEntry>,
        key: String,
        ttlMs: Long
    ): String? {
        val now = System.currentTimeMillis()
        synchronized(cache) {
            val entry = cache[key] ?: return null
            if (now - entry.storedAtMs > ttlMs) {
                cache.remove(key)
                return null
            }
            return entry.reply
        }
    }

    private fun putCachedReply(
        cache: LinkedHashMap<String, CacheEntry>,
        key: String,
        reply: String
    ) {
        synchronized(cache) {
            cache[key] = CacheEntry(reply, System.currentTimeMillis())
        }
    }

    private fun buildHistoryArray(history: List<ConversationTurn>): JSONArray {
        val contents = JSONArray()
        for (h in history) {
            contents.put(
                JSONObject()
                    .put("role", if (h.role == "model") "model" else "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", h.text)))
            )
        }
        return contents
    }

    private fun queryModelText(
        modelName: String,
        apiKey: String,
        prompt: String,
        watchContext: WatchVoiceContext? = null,
        includeTools: Boolean = watchContext?.enableWatchTools == true,
        useSearchGrounding: Boolean = false,
        history: List<ConversationTurn> = emptyList()
    ): HttpModelResult {
        try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"
            val nowText = currentLocalDateTime()
            val ctxSnippet = WatchVoiceActions.buildContextSnippet(watchContext)
            val personaInstruction = WatchVoiceActions.buildPersonaInstruction(watchContext)
            val toolHint = if (includeTools) {
                "If the user requests one or more watch, phone, reply, calendar, web search, note, mode, or webhook actions, call the matching function(s) directly (multiple calls allowed in one turn). "
            } else ""
            val systemText =
                "You are a smartwatch AI assistant. Current local date and time: $nowText. $ctxSnippet$toolHint$personaInstruction"

            val contents = buildHistoryArray(history)
            contents.put(
                JSONObject()
                    .put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", prompt)))
            )

            val jsonBody = JSONObject().apply {
                put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText)))
                )
                put("contents", contents)
                when {
                    includeTools -> put("tools", JSONArray(WatchVoiceActions.TOOLS_JSON))
                    useSearchGrounding -> put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
                }
            }

            val requestBody = jsonBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val request = Request.Builder().url(url).post(requestBody).build()

            client.newCall(request).execute().use { response ->
                val responseString = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    // Never silently strip google_search on HTTP 400 — let caller try the next Search-capable model!
                    if (response.code == 400 && includeTools && !useSearchGrounding) {
                        Log.w(TAG, "Model $modelName rejected tools (400), retrying plain text...")
                        return queryModelText(modelName, apiKey, prompt, watchContext, includeTools = false, useSearchGrounding = false, history = history)
                    }
                    return HttpModelResult(
                        httpCode = response.code,
                        errorMessage = "Gemini API Error ($modelName ${response.code}): $responseString",
                        errorBody = responseString
                    )
                }

                val turn = extractTurnResult(responseString, grounded = useSearchGrounding)
                return if (turn != null) {
                    HttpModelResult(
                        text = (turn as? GeminiTurnResult.TextReply)?.text,
                        turn = turn,
                        httpCode = response.code
                    )
                } else {
                    HttpModelResult(httpCode = response.code, errorMessage = "No response content from Gemini ($modelName).")
                }
            }
        } catch (e: Exception) {
            return HttpModelResult(errorMessage = e.message ?: e.toString())
        }
    }

    private fun queryModelAudio(
        modelName: String,
        apiKey: String,
        base64Audio: String,
        mimeType: String,
        prompt: String,
        includeTools: Boolean = false,
        history: List<ConversationTurn> = emptyList()
    ): HttpModelResult {
        try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"
            val contents = buildHistoryArray(history)
            val parts = JSONArray().apply {
                put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject()
                            .put("mime_type", mimeType)
                            .put("data", base64Audio)
                    )
                )
                put(JSONObject().put("text", prompt))
            }
            contents.put(JSONObject().put("role", "user").put("parts", parts))

            val jsonBody = JSONObject().apply {
                put("contents", contents)
                if (includeTools) {
                    put("tools", JSONArray(WatchVoiceActions.TOOLS_JSON))
                }
            }

            val requestBody = jsonBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val request = Request.Builder().url(url).post(requestBody).build()

            client.newCall(request).execute().use { response ->
                val responseString = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    if (response.code == 400 && includeTools) {
                        Log.w(TAG, "Model $modelName rejected audio tools (400), retrying plain audio...")
                        return queryModelAudio(modelName, apiKey, base64Audio, mimeType, prompt, includeTools = false, history = history)
                    }
                    return HttpModelResult(
                        httpCode = response.code,
                        errorMessage = "Gemini Audio Error ($modelName ${response.code}): $responseString",
                        errorBody = responseString
                    )
                }

                val turn = extractTurnResult(responseString, grounded = false)
                return if (turn != null) {
                    HttpModelResult(
                        text = (turn as? GeminiTurnResult.TextReply)?.text,
                        turn = turn,
                        httpCode = response.code
                    )
                } else {
                    HttpModelResult(httpCode = response.code, errorMessage = "No response content from Gemini audio ($modelName).")
                }
            }
        } catch (e: Exception) {
            return HttpModelResult(errorMessage = e.message ?: e.toString())
        }
    }

    private fun currentLocalDateTime(): String {
        return SimpleDateFormat("EEEE, yyyy-MM-dd hh:mm a z", Locale.getDefault()).format(Date())
    }

    private fun extractTurnResult(responseString: String, grounded: Boolean): GeminiTurnResult? {
        val jsonResponse = JSONObject(responseString)
        val candidates = jsonResponse.optJSONArray("candidates") ?: return null
        if (candidates.length() == 0) return null
        val cand = candidates.getJSONObject(0)
        val parts = cand.optJSONObject("content")?.optJSONArray("parts") ?: return null
        val sb = StringBuilder()
        val matchedActions = mutableListOf<WatchVoiceAction>()

        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.optBoolean("thought", false)) continue
            val fc = part.optJSONObject("functionCall")
            if (fc != null) {
                val fnName = fc.optString("name", "")
                val argsObj = fc.optJSONObject("args")
                val argsMap = linkedMapOf<String, Any?>()
                if (argsObj != null) {
                    val keys = argsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        argsMap[k] = argsObj.opt(k)
                    }
                }
                WatchVoiceActions.parseFunctionCall(fnName, argsMap)?.let { matchedActions.add(it) }
            }
            val chunk = part.optString("text", "")
            if (chunk.isNotEmpty()) {
                sb.append(chunk)
            }
        }
        val text = sb.toString().trim()
        if (matchedActions.isNotEmpty()) {
            return GeminiTurnResult.ActionCall(matchedActions, spokenTranscript = text)
        }
        val hasGrounding = grounded || cand.has("groundingMetadata")
        return text.ifEmpty { null }?.let { GeminiTurnResult.TextReply(it, grounded = hasGrounding) }
    }
}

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

    /**
     * Ask Gemini a text prompt with local instant answers, short-TTL caching,
     * Flash-Lite-first ordering, and per-model 404/429 cooldowns.
     */
    suspend fun askGemini(
        prompt: String,
        watchInfo: WatchInfo? = null
    ): Result<String> {
        val ctx = WatchVoiceContext(watchInfo = watchInfo, enableWatchTools = false)
        return askGeminiWithTools(prompt, ctx).map { turn ->
            when (turn) {
                is GeminiTurnResult.TextReply -> turn.text
                is GeminiTurnResult.ActionCall -> turn.spokenTranscript.ifBlank { "Action requested: ${turn.action}" }
            }
        }
    }

    suspend fun askGeminiWithTools(
        prompt: String,
        watchContext: WatchVoiceContext? = null
    ): Result<GeminiTurnResult> = withContext(Dispatchers.IO) {
        GeminiQuotaSaver.tryAnswerLocally(prompt, watchContext?.watchInfo)?.let { localReply ->
            recordSavedCall("Local answer — 0 API calls")
            return@withContext Result.success(GeminiTurnResult.TextReply(localReply))
        }

        val cacheable = !(watchContext?.enableWatchTools ?: false) && GeminiQuotaSaver.isCacheablePrompt(prompt)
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

        val result = runWithFallbackTurn(apiKey) { model ->
            queryModelText(model, apiKey, prompt, watchContext)
        }
        val turn = result.getOrNull()
        if (turn is GeminiTurnResult.TextReply && cacheable) {
            putCachedReply(textCache, cacheKey, turn.text)
        }
        result
    }

    /**
     * Process audio recorded from the smartwatch's built-in microphone directly with Gemini multimodal.
     * Deduplicates identical audio captures (e.g. accidental double-tap on Test Gemini).
     */
    suspend fun askGeminiAudio(
        audioBytes: ByteArray,
        mimeType: String = "audio/wav"
    ): Result<String> {
        return askGeminiAudioWithTools(audioBytes, mimeType, watchContext = null).map { turn ->
            when (turn) {
                is GeminiTurnResult.TextReply -> turn.text
                is GeminiTurnResult.ActionCall -> turn.spokenTranscript.ifBlank { "Action requested: ${turn.action}" }
            }
        }
    }

    suspend fun askGeminiAudioWithTools(
        audioBytes: ByteArray,
        mimeType: String = "audio/wav",
        watchContext: WatchVoiceContext? = null
    ): Result<GeminiTurnResult> = withContext(Dispatchers.IO) {
        val useTools = watchContext?.enableWatchTools == true
        val audioHash = GeminiQuotaSaver.sha256Hex(audioBytes)
        if (!useTools) {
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
        val toolHint = if (useTools) {
            "If the user is requesting a watch/phone action (toggle DND, raise to wake, music control, brightness, switch watch face, read steps/HR/battery/SpO2/stress/sleep/calories/weather, set reminder/alarm, find phone/watch, sync watch), call the matching function directly instead of answering in text. "
        } else ""
        val promptInstruction =
            "The user spoke into their smartwatch microphone. Current local date and time: $nowText. $ctxSnippet$toolHint" +
            "Otherwise, transcribe their question on one line starting with 'Heard: ', then on the next line answer it concisely in plain text (no markdown or asterisks, under 35 words) for the watch screen. " +
            "Use the current local date and time above if asked about the time or date."

        val result = runWithFallbackTurn(apiKey) { model ->
            queryModelAudio(model, apiKey, base64Audio, mimeType, promptInstruction, useTools)
        }
        val turn = result.getOrNull()
        if (turn is GeminiTurnResult.TextReply && !useTools) {
            putCachedReply(audioCache, audioHash, turn.text)
        }
        result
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
            // If every candidate is cooling down, try Flash-Lite first anyway so user isn't permanently locked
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

    private fun queryModelText(
        modelName: String,
        apiKey: String,
        prompt: String,
        watchContext: WatchVoiceContext? = null,
        includeTools: Boolean = watchContext?.enableWatchTools == true
    ): HttpModelResult {
        try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"
            val nowText = currentLocalDateTime()
            val ctxSnippet = WatchVoiceActions.buildContextSnippet(watchContext)
            val toolHint = if (includeTools) {
                "If the user asks to control the watch or phone, switch watch face, check telemetry, or set a reminder/alarm, call the matching function. "
            } else ""
            val systemInstruction =
                "You are a concise tactical AI assistant for a smartwatch. Current local date and time: $nowText. $ctxSnippet$toolHint" +
                "Provide plain-text answers (no markdown or asterisks) under 35 words, clear, high-contrast, easily readable on wrist. " +
                "Use the current local date and time above if asked about the time or date. Prompt: "

            val jsonBody = JSONObject().apply {
                val contents = JSONArray().apply {
                    val contentObj = JSONObject().apply {
                        val parts = JSONArray().apply {
                            val partObj = JSONObject().apply {
                                put("text", systemInstruction + prompt)
                            }
                            put(partObj)
                        }
                        put("parts", parts)
                    }
                    put(contentObj)
                }
                put("contents", contents)
                if (includeTools) {
                    put("tools", JSONArray(WatchVoiceActions.TOOLS_JSON))
                }
            }

            val mediaType = "application/json; charset=utf-8".toMediaType()
            val requestBody = jsonBody.toString().toRequestBody(mediaType)

            val request = Request.Builder()
                .url(url)
                .post(requestBody)
                .build()

            client.newCall(request).execute().use { response ->
                val responseString = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    if (response.code == 400 && includeTools) {
                        Log.w(TAG, "Model $modelName rejected tools (400), retrying plain text...")
                        return queryModelText(modelName, apiKey, prompt, watchContext, includeTools = false)
                    }
                    return HttpModelResult(
                        httpCode = response.code,
                        errorMessage = "Gemini API Error ($modelName ${response.code}): $responseString",
                        errorBody = responseString
                    )
                }

                val turn = extractTurnResult(responseString)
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
        includeTools: Boolean = false
    ): HttpModelResult {
        try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"

            val jsonBody = JSONObject().apply {
                val contents = JSONArray().apply {
                    val contentObj = JSONObject().apply {
                        val parts = JSONArray().apply {
                            val audioPart = JSONObject().apply {
                                val inlineData = JSONObject().apply {
                                    put("mime_type", mimeType)
                                    put("data", base64Audio)
                                }
                                put("inline_data", inlineData)
                            }
                            val textPart = JSONObject().apply {
                                put("text", prompt)
                            }
                            put(audioPart)
                            put(textPart)
                        }
                        put("parts", parts)
                    }
                    put(contentObj)
                }
                put("contents", contents)
                if (includeTools) {
                    put("tools", JSONArray(WatchVoiceActions.TOOLS_JSON))
                }
            }

            val mediaType = "application/json; charset=utf-8".toMediaType()
            val requestBody = jsonBody.toString().toRequestBody(mediaType)

            val request = Request.Builder()
                .url(url)
                .post(requestBody)
                .build()

            client.newCall(request).execute().use { response ->
                val responseString = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    if (response.code == 400 && includeTools) {
                        Log.w(TAG, "Model $modelName rejected audio tools (400), retrying plain audio...")
                        return queryModelAudio(modelName, apiKey, base64Audio, mimeType, prompt, includeTools = false)
                    }
                    return HttpModelResult(
                        httpCode = response.code,
                        errorMessage = "Gemini Audio Error ($modelName ${response.code}): $responseString",
                        errorBody = responseString
                    )
                }

                val turn = extractTurnResult(responseString)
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

    private fun extractTurnResult(responseString: String): GeminiTurnResult? {
        val jsonResponse = JSONObject(responseString)
        val candidates = jsonResponse.optJSONArray("candidates") ?: return null
        if (candidates.length() == 0) return null
        val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts") ?: return null
        val sb = StringBuilder()
        var matchedAction: WatchVoiceAction? = null

        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.optBoolean("thought", false)) continue
            val fc = part.optJSONObject("functionCall")
            if (fc != null && matchedAction == null) {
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
                matchedAction = WatchVoiceActions.parseFunctionCall(fnName, argsMap)
            }
            val chunk = part.optString("text", "")
            if (chunk.isNotEmpty()) {
                sb.append(chunk)
            }
        }
        val text = sb.toString().trim()
        if (matchedAction != null) {
            return GeminiTurnResult.ActionCall(matchedAction, spokenTranscript = text)
        }
        return text.ifEmpty { null }?.let { GeminiTurnResult.TextReply(it) }
    }
}

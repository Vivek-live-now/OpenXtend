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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class GeminiService(private val context: Context) {

    companion object {
        private const val TAG = "GeminiService"
        private const val PREFS_NAME = "openxtend_gemini_prefs"
        private const val KEY_API_KEY = "gemini_api_key"
        private val MODEL_CANDIDATES = listOf(
            "gemini-2.0-flash",
            "gemini-1.5-flash",
            "gemini-flash-latest",
            "gemini-2.5-flash",
            "gemini-3.8-flash",
            "gemini-3.5-flash"
        )
    }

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

    /**
     * Ask Gemini a text prompt with smart fallback across models.
     */
    suspend fun askGemini(prompt: String): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = getApiKey()
        if (apiKey.isBlank()) {
            return@withContext Result.failure(Exception("Gemini API key is not configured."))
        }

        if (apiKey.startsWith("gen-lang-client", ignoreCase = true)) {
            return@withContext Result.failure(
                Exception("'$apiKey' is a Google Cloud Project ID, NOT an API key!\n\nPlease open https://aistudio.google.com/apikey and copy your Gemini API key.")
            )
        }

        var lastError: Exception? = null
        for (model in MODEL_CANDIDATES) {
            val res = queryModelText(model, apiKey, prompt)
            if (res.isSuccess) {
                return@withContext res
            }
            lastError = res.exceptionOrNull() as? Exception
            Log.w(TAG, "Model $model failed: ${lastError?.message}, trying next candidate...")
        }

        Result.failure(lastError ?: Exception("All Gemini model candidates failed."))
    }

    /**
     * Process audio recorded from the smartwatch's built-in microphone directly with Gemini multimodal.
     */
    suspend fun askGeminiAudio(
        audioBytes: ByteArray,
        mimeType: String = "audio/wav"
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = getApiKey()
        if (apiKey.isBlank()) {
            return@withContext Result.failure(Exception("Gemini API key is not configured."))
        }

        val base64Audio = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
        val nowText = currentLocalDateTime()
        val promptInstruction =
            "The user spoke into their smartwatch microphone. Current local date and time: $nowText. " +
            "Transcribe their question on one line starting with 'Heard: ', then on the next line answer it concisely in plain text (no markdown or asterisks, under 35 words) for the watch screen. " +
            "Use the current local date and time above if asked about the time or date."

        var lastError: Exception? = null
        for (model in MODEL_CANDIDATES) {
            val res = queryModelAudio(model, apiKey, base64Audio, mimeType, promptInstruction)
            if (res.isSuccess) {
                return@withContext res
            }
            lastError = res.exceptionOrNull() as? Exception
            Log.w(TAG, "Model $model audio failed: ${lastError?.message}, trying next candidate...")
        }

        Result.failure(lastError ?: Exception("Failed to process watch audio with Gemini."))
    }

    private fun queryModelText(modelName: String, apiKey: String, prompt: String): Result<String> {
        try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"
            val nowText = currentLocalDateTime()
            val systemInstruction =
                "You are a concise tactical AI assistant for a smartwatch. Current local date and time: $nowText. " +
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
            }

            val mediaType = "application/json; charset=utf-8".toMediaType()
            val requestBody = jsonBody.toString().toRequestBody(mediaType)

            val request = Request.Builder()
                .url(url)
                .post(requestBody)
                .build()

            val response = client.newCall(request).execute()
            val responseString = response.body?.string() ?: ""

            if (!response.isSuccessful) {
                return Result.failure(Exception("Gemini API Error ($modelName ${response.code}): $responseString"))
            }

            val text = extractReplyText(responseString)
            if (text != null) {
                return Result.success(text)
            }

            return Result.failure(Exception("No response content from Gemini."))
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    private fun queryModelAudio(
        modelName: String,
        apiKey: String,
        base64Audio: String,
        mimeType: String,
        prompt: String
    ): Result<String> {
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
            }

            val mediaType = "application/json; charset=utf-8".toMediaType()
            val requestBody = jsonBody.toString().toRequestBody(mediaType)

            val request = Request.Builder()
                .url(url)
                .post(requestBody)
                .build()

            val response = client.newCall(request).execute()
            val responseString = response.body?.string() ?: ""

            if (!response.isSuccessful) {
                return Result.failure(Exception("Gemini Audio Error ($modelName ${response.code}): $responseString"))
            }

            val text = extractReplyText(responseString)
            if (text != null) {
                return Result.success(text)
            }

            return Result.failure(Exception("No response content from Gemini audio."))
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    private fun currentLocalDateTime(): String {
        return SimpleDateFormat("EEEE, yyyy-MM-dd hh:mm a z", Locale.getDefault()).format(Date())
    }

    private fun extractReplyText(responseString: String): String? {
        val jsonResponse = JSONObject(responseString)
        val candidates = jsonResponse.optJSONArray("candidates") ?: return null
        if (candidates.length() == 0) return null
        val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts") ?: return null
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.optBoolean("thought", false)) continue
            val chunk = part.optString("text", "")
            if (chunk.isNotEmpty()) {
                sb.append(chunk)
            }
        }
        val result = sb.toString().trim()
        return result.ifEmpty { null }
    }
}

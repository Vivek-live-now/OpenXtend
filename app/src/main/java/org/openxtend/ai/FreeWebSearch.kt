package org.openxtend.ai

import okhttp3.OkHttpClient
import okhttp3.Request
import org.openxtend.watchface.IwfContainerCodec
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Zero-quota, zero-API-key live web search fallback used whenever Gemini's native
 * `google_search` grounding hits free-tier HTTP 429 / 400.
 *
 * Sources:
 * 1. DuckDuckGo Instant Answer JSON (great for facts, definitions, entities)
 * 2. Google News RSS feed (great for live news, cricket/sports scores, breaking events)
 */
object FreeWebSearch {

    private val TITLE_TAG_REGEX = Regex("""<item>.*?<title>(.*?)</title>.*?</item>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val CDATA_REGEX = Regex("""<!\[CDATA\[(.*?)]]>""", RegexOption.DOT_MATCHES_ALL)
    private val HTML_TAG_REGEX = Regex("""<[^>]+>""")

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    fun searchLiveContext(query: String, maxHeadlines: Int = 4): String {
        val clean = query.trim()
        if (clean.isEmpty()) return ""
        val encoded = URLEncoder.encode(clean, "UTF-8")

        // 1. DuckDuckGo Instant Answer (facts / quick summary)
        val ddgSnippet = runCatching {
            val req = Request.Builder()
                .url("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
                .header("User-Agent", "OpenXtend/3.7")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching ""
                val body = resp.body?.string().orEmpty()
                parseDuckDuckGoSnippet(body)
            }
        }.getOrDefault("")

        // 2. Google News RSS (fresh headlines / scores / breaking updates)
        val newsItems = runCatching {
            val req = Request.Builder()
                .url("https://news.google.com/rss/search?q=$encoded&hl=en-IN&gl=IN&ceid=IN:en")
                .header("User-Agent", "OpenXtend/3.7")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching emptyList()
                val xml = resp.body?.string().orEmpty()
                parseRssHeadlines(xml, maxHeadlines)
            }
        }.getOrDefault(emptyList())

        val parts = mutableListOf<String>()
        if (ddgSnippet.isNotBlank()) parts.add(ddgSnippet)
        if (newsItems.isNotEmpty()) parts.add(newsItems.joinToString(" | "))
        return parts.joinToString(" | ").take(900)
    }

    fun parseDuckDuckGoSnippet(jsonBody: String): String {
        if (jsonBody.isBlank()) return ""
        return runCatching {
            @Suppress("UNCHECKED_CAST")
            val map = IwfContainerCodec.parseJson(jsonBody) as? Map<String, Any?> ?: return@runCatching ""
            val abs = map["AbstractText"]?.toString()?.trim().orEmpty()
            if (abs.isNotEmpty()) return@runCatching abs.take(280)
            val ans = map["Answer"]?.toString()?.trim().orEmpty()
            if (ans.isNotEmpty()) return@runCatching ans.take(220)
            ""
        }.getOrDefault("")
    }

    fun parseRssHeadlines(xml: String, maxItems: Int = 4): List<String> {
        if (xml.isBlank()) return emptyList()
        val out = mutableListOf<String>()
        for (match in TITLE_TAG_REGEX.findAll(xml)) {
            if (out.size >= maxItems) break
            var raw = match.groupValues.getOrNull(1).orEmpty()
            raw = CDATA_REGEX.find(raw)?.groupValues?.getOrNull(1) ?: raw
            raw = raw.replace(HTML_TAG_REGEX, "")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (raw.isNotEmpty()) {
                out.add(raw.take(120))
            }
        }
        return out
    }
}

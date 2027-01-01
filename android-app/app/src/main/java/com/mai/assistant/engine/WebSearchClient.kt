package com.mai.assistant.engine

import com.mai.assistant.data.WebSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

data class WebLookupResult(
    val ok: Boolean,
    val query: String,
    val summary: String = "",
    val sources: List<WebSource> = emptyList(),
    val offlineError: String? = null,
)

/**
 * Zero-API-key live web lookup on Dispatchers.IO:
 * - Open-Meteo (live weather, zero key)
 * - DuckDuckGo Instant Answer API + HTML/Lite search parser
 * - Wikipedia REST summary API
 * - Safe capped top-page text fetch (128 KB max, strict public URL check, tight timeouts)
 * Gracefully falls back when offline or timed out.
 */
object WebSearchClient {

    private const val MAX_BYTES = 128 * 1024
    private const val USER_AGENT = "MAi-Android/1.0 (+offline-local-lookup)"

    fun needsWebSearch(raw: String): Boolean {
        val t = raw.trim().lowercase()
        if (t.length < 3) return false
        val triggers = listOf(
            "search online", "search web", "web search", "look up", "lookup",
            "today's weather", "weather", "mausam", "temperature", "forecast",
            "latest news", "news ", "taza khabar", "breaking", "current ",
            "today", "aaj ", "price of", "rate of", "score",
            "who is ", "what is ", "when is ", "where is ", "define ",
            "kya hai", "kaun hai", "latest ", "2026", "2027",
        )
        return triggers.any { t.contains(it) }
    }

    fun extractQuery(raw: String): String {
        val trimmed = raw.trim()
        val lc = trimmed.lowercase()
        val prefixes = listOf(
            "search online for ", "search the web for ", "search web for ",
            "web search ", "search online ", "look up ", "lookup ",
            "internet pe search karo ", "online search karo ",
        )
        for (p in prefixes) {
            if (lc.startsWith(p)) {
                val rest = trimmed.substring(p.length).trim()
                if (rest.isNotEmpty()) return rest
            }
        }
        return trimmed
    }

    fun extractWeatherCity(raw: String): String? {
        val lc = raw.trim().lowercase()
        val isWeather = lc.contains("weather") || lc.contains("mausam") ||
            lc.contains("temperature") || lc.contains("forecast")
        if (!isWeather) return null
        val markers = listOf("weather in ", "weather at ", "weather of ", "mausam in ", "temperature in ", "forecast for ", "forecast in ")
        for (m in markers) {
            val idx = lc.indexOf(m)
            if (idx >= 0) {
                val city = raw.substring(idx + m.length)
                    .trim().trim('?', '.', '!', ',')
                    .replace(Regex("\\s+(today|now|right now)$", RegexOption.IGNORE_CASE), "")
                    .trim()
                if (city.isNotEmpty()) return city
            }
        }
        return "New Delhi"
    }

    fun isPublicHttpUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (!(trimmed.startsWith("https://") || trimmed.startsWith("http://"))) return false
        val host = trimmed.substringAfter("://").substringBefore('/').substringAfterLast('@').substringBefore(':').lowercase()
        if (host.isEmpty() || host == "localhost" || host.endsWith(".local")) return false
        if (host == "127.0.0.1" || host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.")) return false
        return true
    }

    fun htmlToReadableText(html: String, maxChars: Int = 650): String {
        var s = html
        for (tag in listOf("script", "style", "noscript", "svg", "head", "nav", "footer")) {
            s = s.replace(Regex("<$tag[^>]*>[\\s\\S]*?</$tag>", RegexOption.IGNORE_CASE), " ")
        }
        s = s.replace(Regex("<[^>]+>"), " ")
        s = s.replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&nbsp;", " ")
        val collapsed = s.replace(Regex("\\s+"), " ").trim()
        return if (collapsed.length <= maxChars) collapsed else collapsed.take(maxChars) + "…"
    }

    fun parseDdgHtmlResults(html: String, maxItems: Int = 4): List<WebSource> {
        val out = mutableListOf<WebSource>()
        val anchorRegex = Regex("""href="([^"]+)"[^>]*class="[^"]*(?:result__a|result-link)[^"]*"[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)
        val altRegex = Regex("""class="[^"]*(?:result__a|result-link)[^"]*"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)

        val matches = anchorRegex.findAll(html).toList() + altRegex.findAll(html).toList()
        for (m in matches) {
            if (out.size >= maxItems) break
            var rawHref = m.groupValues[1].replace("&amp;", "&")
            if (rawHref.contains("uddg=")) {
                val enc = rawHref.substringAfter("uddg=").substringBefore('&')
                rawHref = runCatching { URLDecoder.decode(enc, "UTF-8") }.getOrDefault(rawHref)
            } else if (rawHref.startsWith("//")) {
                rawHref = "https:$rawHref"
            }
            if (!isPublicHttpUrl(rawHref)) continue
            val title = htmlToReadableText(m.groupValues[2], 110)
            if (title.isEmpty()) continue
            val windowEnd = (m.range.last + 600).coerceAtMost(html.length)
            val snipRegion = html.substring(m.range.last, windowEnd)
            val snipMatch = Regex("""class="[^"]*(?:result__snippet|result-snippet)[^"]*"[^>]*>([\s\S]*?)</(?:a|td|div)>""", RegexOption.IGNORE_CASE).find(snipRegion)
            val snippet = snipMatch?.let { htmlToReadableText(it.groupValues[1], 240) }.orEmpty()
            if (out.none { it.url == rawHref }) {
                out.add(WebSource(title, rawHref, snippet, "duckduckgo"))
            }
        }
        return out
    }

    suspend fun lookup(rawQuery: String): WebLookupResult = withContext(Dispatchers.IO) {
        val query = extractQuery(rawQuery)
        try {
            // 1. Live weather shortcut via Open-Meteo
            extractWeatherCity(query)?.let { city ->
                fetchWeather(city)?.let { return@withContext it }
            }

            val sources = mutableListOf<WebSource>()
            fetchDdgInstant(query).forEach { sources.add(it) }
            fetchWikipediaSummary(query)?.let { w ->
                if (sources.none { it.url == w.url }) sources.add(w)
            }
            if (sources.size < 3) {
                fetchDdgHtml(query).forEach { item ->
                    if (sources.size < 4 && sources.none { it.url == item.url }) sources.add(item)
                }
            }

            if (sources.isEmpty()) {
                return@withContext WebLookupResult(
                    ok = false,
                    query = query,
                    offlineError = "No live web results reachable (offline or timed out). Falling back locally.",
                )
            }

            // Enrich top DDG snippet gently if too short
            if (sources[0].provider == "duckduckgo" && sources[0].snippet.length < 100) {
                fetchCapped(sources[0].url)?.let { page ->
                    val text = htmlToReadableText(page, 600)
                    if (text.length > sources[0].snippet.length) {
                        sources[0] = sources[0].copy(snippet = text)
                    }
                }
            }

            val summary = sources.take(3).joinToString("\n") { s ->
                if (s.snippet.isBlank()) "• ${s.title}"
                else "• ${s.title}: ${s.snippet.take(240)}"
            }
            WebLookupResult(ok = true, query = query, summary = summary, sources = sources)
        } catch (e: Exception) {
            WebLookupResult(
                ok = false,
                query = query,
                offlineError = "Web lookup unavailable (${e.message ?: "offline"}). Falling back locally.",
            )
        }
    }

    fun formatContextForPrompt(lookup: WebLookupResult): String {
        if (!lookup.ok || lookup.sources.isEmpty()) return ""
        val sb = StringBuilder("\n\nLive Web Search Context for \"${lookup.query}\":\n")
        lookup.sources.take(4).forEachIndexed { i, s ->
            sb.append("[${i + 1}] ${s.title} (${s.url}): ${s.snippet.take(280)}\n")
        }
        sb.append("Use these fresh facts directly.")
        return sb.toString()
    }

    private fun fetchWeather(city: String): WebLookupResult? {
        val enc = URLEncoder.encode(city, "UTF-8")
        val geoRaw = fetchCapped("https://geocoding-api.open-meteo.com/v1/search?name=$enc&count=1&format=json") ?: return null
        val loc = JSONObject(geoRaw).optJSONArray("results")?.optJSONObject(0) ?: return null
        val lat = loc.optDouble("latitude", Double.NaN)
        val lon = loc.optDouble("longitude", Double.NaN)
        if (lat.isNaN() || lon.isNaN()) return null
        val name = loc.optString("name", city)
        val country = loc.optString("country", "")
        val fcRaw = fetchCapped(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,relative_humidity_2m,apparent_temperature,wind_speed_10m,weather_code&timezone=auto"
        ) ?: return null
        val cur = JSONObject(fcRaw).optJSONObject("current") ?: return null
        val temp = cur.optDouble("temperature_2m", 0.0)
        val feels = cur.optDouble("apparent_temperature", temp)
        val hum = cur.optInt("relative_humidity_2m", 0)
        val wind = cur.optDouble("wind_speed_10m", 0.0)
        val code = cur.optInt("weather_code", 0)
        val cond = when (code) {
            0 -> "Clear sky"
            1, 2, 3 -> "Partly cloudy"
            45, 48 -> "Foggy"
            in 51..57 -> "Drizzle"
            in 61..67 -> "Rain"
            in 71..77 -> "Snow"
            in 80..82 -> "Rain showers"
            in 95..99 -> "Thunderstorm"
            else -> "Mixed conditions"
        }
        val place = if (country.isEmpty()) name else "$name, $country"
        val summary = String.format("%s: %.1f°C (%s), feels like %.1f°C, humidity %d%%, wind %.1f km/h.", place, temp, cond, feels, hum, wind)
        return WebLookupResult(
            ok = true,
            query = "weather $place",
            summary = summary,
            sources = listOf(WebSource("Open-Meteo Weather — $place", "https://open-meteo.com/en/docs", summary, "open-meteo")),
        )
    }

    private fun fetchDdgInstant(query: String): List<WebSource> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val raw = fetchCapped("https://api.duckduckgo.com/?q=$enc&format=json&no_html=1&skip_disambig=1") ?: return emptyList()
        val j = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<WebSource>()
        val absText = j.optString("AbstractText", "").trim()
        val absUrl = j.optString("AbstractURL", "").trim()
        val heading = j.optString("Heading", query).trim().ifEmpty { query }
        if (absText.isNotEmpty() && isPublicHttpUrl(absUrl)) {
            out.add(WebSource(heading, absUrl, absText.take(360), "duckduckgo"))
        }
        val answer = j.optString("Answer", "").trim()
        if (answer.isNotEmpty() && out.isEmpty()) {
            out.add(WebSource("Instant Answer: $query", "https://duckduckgo.com/?q=$enc", answer.take(280), "duckduckgo"))
        }
        return out
    }

    private fun fetchWikipediaSummary(query: String): WebSource? {
        val enc = URLEncoder.encode(query, "UTF-8")
        val raw = fetchCapped("https://en.wikipedia.org/w/api.php?action=opensearch&search=$enc&limit=1&namespace=0&format=json") ?: return null
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return null
        val title = arr.optJSONArray(1)?.optString(0)?.takeIf { it.isNotBlank() } ?: return null
        val titleEnc = URLEncoder.encode(title, "UTF-8").replace("+", "%20")
        val sumRaw = fetchCapped("https://en.wikipedia.org/api/rest_v1/page/summary/$titleEnc") ?: return null
        val sumJson = runCatching { JSONObject(sumRaw) }.getOrNull() ?: return null
        val extract = sumJson.optString("extract", "").trim()
        if (extract.isEmpty()) return null
        val pageUrl = sumJson.optJSONObject("content_urls")?.optJSONObject("desktop")?.optString("page")
            ?.takeIf { isPublicHttpUrl(it) } ?: "https://en.wikipedia.org"
        return WebSource("$title (Wikipedia)", pageUrl, extract.take(400), "wikipedia")
    }

    private fun fetchDdgHtml(query: String): List<WebSource> {
        val enc = URLEncoder.encode(query, "UTF-8")
        fetchCapped("https://html.duckduckgo.com/html/?q=$enc")?.let { html ->
            val parsed = parseDdgHtmlResults(html, 4)
            if (parsed.isNotEmpty()) return parsed
        }
        fetchCapped("https://lite.duckduckgo.com/lite/?q=$enc")?.let { html ->
            return parseDdgHtmlResults(html, 4)
        }
        return emptyList()
    }

    private fun fetchCapped(url: String): String? {
        if (!isPublicHttpUrl(url)) return null
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 3000
                readTimeout = 4500
                setRequestProperty("User-Agent", USER_AGENT)
            }
            if (conn.responseCode !in 200..299) return null
            BufferedInputStream(conn.inputStream).use { input ->
                val buf = ByteArray(8 * 1024)
                val out = java.io.ByteArrayOutputStream()
                while (out.size() < MAX_BYTES) {
                    val remaining = MAX_BYTES - out.size()
                    val n = input.read(buf, 0, buf.size.coerceAtMost(remaining))
                    if (n == -1) break
                    out.write(buf, 0, n)
                }
                out.toString("UTF-8")
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}

package com.vgt.moviemax.tv

import android.net.Uri
import android.text.Html
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Direct FawaNews football / sports schedule + HLS stream resolver.
 *
 * FawaNews lists today's events on its homepage. Each event page embeds one
 * or more HLS URLs as JavaScript string expressions. This client scrapes both
 * layers on-device so football streams no longer depend on the ScoreSwiss API
 * (or any MovieMax backend).
 */
object FawaNewsClient {
    private const val TAG = "FawaNewsClient"
    private const val BASE_URL = "http://www.fawanews.sc/"
    private const val REFERER = "http://www.fawanews.sc/"
    private const val ORIGIN = "http://www.fawanews.sc"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val CACHE_TTL_MS = 30_000L

    private data class HomeEvent(
        val href: String,
        val title: String,
        val league: String,
        val time: String,
        val thumbnail: String?,
    )

    private val cacheLock = Any()
    private var cachedMatches: List<LiveMatchResponse> = emptyList()
    private var cachedAtMs = 0L

    fun fetchMatches(forceRefresh: Boolean = false): List<LiveMatchResponse> {
        synchronized(cacheLock) {
            if (!forceRefresh &&
                cachedMatches.isNotEmpty() &&
                System.currentTimeMillis() - cachedAtMs < CACHE_TTL_MS
            ) {
                return cachedMatches
            }
        }

        val homeHtml = fetchText(BASE_URL, BASE_URL) ?: return emptyList()
        val events = parseHomeEvents(homeHtml)
        if (events.isEmpty()) {
            Log.w(TAG, "FawaNews homepage has no events")
            return emptyList()
        }

        val executor = Executors.newFixedThreadPool(8)
        val matches: List<LiveMatchResponse> = try {
            val tasks = events.map { event ->
                Callable<LiveMatchResponse?> {
                    val pageUrl = BASE_URL + Uri.encode(event.href)
                    val html = fetchText(pageUrl, BASE_URL) ?: return@Callable null
                    val urls = extractStreamUrls(html)
                    if (urls.isEmpty()) return@Callable null
                    LiveMatchResponse(
                        id = "fawa-" + Integer.toHexString(event.href.hashCode()),
                        title = event.title,
                        time = event.time.ifBlank { "Live" },
                        scheduledTime = event.time.takeIf { it.isNotBlank() },
                        league = event.league,
                        thumbnail = event.thumbnail,
                        streamUrl = urls.first(),
                        referrer = REFERER,
                        origin = ORIGIN,
                        userAgent = USER_AGENT,
                        cookie = null,
                    )
                }
            }
            executor.invokeAll(tasks, 30, TimeUnit.SECONDS)
                .mapNotNull { future ->
                    if (future.isCancelled) null
                    else runCatching { future.get() }.getOrNull()
                }
        } catch (error: Exception) {
            Log.w(TAG, "FawaNews match resolve failed", error)
            emptyList()
        } finally {
            executor.shutdownNow()
        }

        Log.i(TAG, "FawaNews events=${events.size} playable=${matches.size}")
        if (matches.isNotEmpty()) {
            synchronized(cacheLock) {
                cachedMatches = matches
                cachedAtMs = System.currentTimeMillis()
            }
        }
        return matches
    }

    // MARK: - Homepage parsing

    private fun parseHomeEvents(html: String): List<HomeEvent> {
        val chunks = html.split(Regex("(?=<div class=\"user-item[ \"])"))
        val events = LinkedHashMap<String, HomeEvent>()
        for (chunk in chunks) {
            if (!chunk.contains("user-item__playing")) continue
            val href = Regex("""<a href="([^"]+\.html)"""").find(chunk)
                ?.groupValues?.get(1)?.trim().orEmpty()
            if (href.isBlank()) continue
            val name = Regex("""user-item__name">([^<]+)""").find(chunk)
                ?.groupValues?.get(1)?.trim().orEmpty()
            if (name.isBlank()) continue
            val playing = Regex("""user-item__playing">([^<]+)""").find(chunk)
                ?.groupValues?.get(1)?.trim().orEmpty()
            val image = Regex("""<img src="([^"]+)"""").find(chunk)
                ?.groupValues?.get(1)?.trim()?.takeIf { it.startsWith("http") }
            val (league, time) = splitLeagueAndTime(playing)
            events[href] = HomeEvent(
                href = href,
                title = decodeHtml(name),
                league = decodeHtml(league).ifBlank { "Live Sports" },
                time = time,
                thumbnail = image,
            )
        }
        return events.values.toList()
    }

    private fun splitLeagueAndTime(playing: String): Pair<String, String> {
        val text = playing.trim()
        val match = Regex("""^(.*?)\s+(\d{1,2}:\d{2})\s*$""").find(text)
        return if (match != null) {
            match.groupValues[1].trim() to match.groupValues[2]
        } else {
            text to ""
        }
    }

    private fun decodeHtml(value: String): String {
        return runCatching {
            Html.fromHtml(value, Html.FROM_HTML_MODE_LEGACY).toString()
        }.getOrDefault(value).trim()
    }

    // MARK: - Match page stream extraction

    /**
     * Evaluates the small JavaScript variable block before `new Clappr.Player`.
     * Handles both shapes used by FawaNews:
     *   var d1 = "..."; var d2 = "..."; var d3 = "..."; var VVVV = [d1 + d2 + d3];
     *   var S1 = ["...", "..."]; var S2 = "..."; var S3 = "..."; var looo = [];
     *   for (var i = 0; i < S1.length; i++) { looo.push(S1[i] + S2 + S3); }
     */
    private fun extractStreamUrls(html: String): List<String> {
        val playerStart = html.indexOf("id=\"player\"")
        if (playerStart < 0) return emptyList()
        val clapprStart = html.indexOf("new Clappr.Player", playerStart)
        if (clapprStart < 0) return emptyList()
        val scriptClose = html.indexOf("</script>", clapprStart)
        val playerEnd = if (scriptClose > clapprStart) scriptClose else minOf(html.length, clapprStart + 1200)
        val script = html.substring(playerStart, playerEnd)

        val variables = HashMap<String, Any>()
        val declaration = Regex("""var\s+([A-Za-z_$][\w$]*)\s*=\s*([^;]+);""")
        for (match in declaration.findAll(script)) {
            val name = match.groupValues[1]
            val rhs = match.groupValues[2].trim()
            if (rhs.startsWith("[")) {
                val close = rhs.lastIndexOf(']')
                val inner = if (close > 0) rhs.substring(1, close).trim() else ""
                val values = ArrayList<String>()
                if (inner.isNotEmpty()) {
                    for (expression in splitTopLevel(inner, ',')) {
                        evalExpression(expression, variables, emptyMap())?.let(values::add)
                    }
                }
                variables[name] = values
            } else {
                evalExpression(rhs, variables, emptyMap())?.let { variables[name] = it }
            }
        }

        val loopPattern = Regex(
            """for\s*\(\s*var\s+([A-Za-z_$][\w$]*)\s*=\s*0\s*;\s*\1\s*<\s*([A-Za-z_$][\w$]*)\.length\s*;\s*\1\+\+\s*\)\s*\{([^}]*)\}""",
        )
        val pushPattern = Regex("""([A-Za-z_$][\w$]*)\.push\(([^)]+)\)""")
        for (loop in loopPattern.findAll(script)) {
            val indexName = loop.groupValues[1]
            val arrayName = loop.groupValues[2]
            val array = variables[arrayName] as? List<*> ?: continue
            val push = pushPattern.find(loop.groupValues[3]) ?: continue
            val targetName = push.groupValues[1]
            val expression = push.groupValues[2]
            val target = ArrayList<String>()
            (variables[targetName] as? List<*>)?.forEach { value ->
                if (value is String) target.add(value)
            }
            for (index in array.indices) {
                evalExpression(expression, variables, mapOf(indexName to index))?.let(target::add)
            }
            variables[targetName] = target
        }

        val sourceName = Regex("""source\s*:\s*([A-Za-z_$][\w$]*)\s*\[""")
            .find(script)?.groupValues?.get(1)
        val rawList = sourceName?.let { variables[it] as? List<*> }
            ?: variables.values.filterIsInstance<List<*>>().lastOrNull()
        return rawList.orEmpty()
            .filterIsInstance<String>()
            .filter { url ->
                url.startsWith("http", ignoreCase = true) &&
                    (url.contains("m3u8", ignoreCase = true) ||
                        url.contains("m3u", ignoreCase = true))
            }
            .distinct()
    }

    private fun evalExpression(
        expression: String,
        variables: Map<String, Any>,
        indices: Map<String, Int>,
    ): String? {
        val parts = splitTopLevel(expression.trim(), '+')
        if (parts.isEmpty()) return null
        val out = StringBuilder()
        for (raw in parts) {
            val token = raw.trim()
            if (token.isEmpty()) continue
            if (token.length >= 2 &&
                ((token.startsWith("\"") && token.endsWith("\"")) ||
                    (token.startsWith("'") && token.endsWith("'")))
            ) {
                out.append(unescapeJs(token.substring(1, token.length - 1)))
                continue
            }
            val indexed = Regex("""^([A-Za-z_$][\w$]*)\[([^\]]+)]$""").find(token)
            if (indexed != null) {
                val array = variables[indexed.groupValues[1]] as? List<*> ?: return null
                val indexToken = indexed.groupValues[2].trim()
                val index = indices[indexToken] ?: indexToken.toIntOrNull() ?: return null
                val value = array.getOrNull(index) as? String ?: return null
                out.append(value)
                continue
            }
            val value = variables[token] as? String
                ?: token.takeIf { it.toLongOrNull() != null }
                ?: return null
            out.append(value)
        }
        return out.toString()
    }

    private fun splitTopLevel(input: String, delimiter: Char): List<String> {
        val parts = ArrayList<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var escaped = false
        for (char in input) {
            if (escaped) {
                current.append(char)
                escaped = false
                continue
            }
            if (quote != null) {
                current.append(char)
                if (char == '\\') {
                    escaped = true
                } else if (char == quote) {
                    quote = null
                }
                continue
            }
            when (char) {
                '"', '\'' -> {
                    quote = char
                    current.append(char)
                }
                delimiter -> {
                    parts.add(current.toString())
                    current.setLength(0)
                }
                else -> current.append(char)
            }
        }
        parts.add(current.toString())
        return parts
    }

    private fun unescapeJs(value: String): String {
        return value
            .replace("\\/", "/")
            .replace("\\\"", "\"")
            .replace("\\'", "'")
            .replace("\\\\", "\\")
    }

    // MARK: - HTTP

    private fun fetchText(url: String, referer: String): String? {
        return try {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty(
                    "Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                )
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                setRequestProperty("Referer", referer)
                connect()
            }
            val code = connection.responseCode
            val body = if (code in 200..299) {
                connection.inputStream.bufferedReader().use { it.readText() }
            } else {
                connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            }
            connection.disconnect()
            if (code !in 200..299) {
                Log.w(TAG, "HTTP $code for $url")
                null
            } else {
                body.takeIf { it.isNotBlank() }
            }
        } catch (error: Exception) {
            Log.w(TAG, "Fetch failed $url", error)
            null
        }
    }
}

package com.vgt.moviemax.tv

/**
 * Google Assistant does not know the brand "MovieMax", so it almost always
 * transcribes it as "movie mass" or "moving mass". Rewrite those before search.
 */
object VoiceQueryNormalizer {

    private val extraSpace = Regex("""\s+""")

    private val appName = Regex(
        """\b(?:""" +
            """moviemax|""" +
            """movie[-' ]*maxx?(?:ed)?|""" +
            """movie[-' ]*mass(?:es)?|""" +
            """moving[-' ]*mass(?:es)?|""" +
            """moving[-' ]*maxx?|""" +
            """movie[-' ]*(?:mas|maze|maths?|mess|mags?|mack|macs|mask|mast|mash|moss|maps?)|""" +
            """movies[-' ]*(?:max|mass)""" +
            """)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val assistantPrefix = Regex(
        """^(?:hey google|ok(?:ay)? google|hi google)[, ]+""",
        RegexOption.IGNORE_CASE,
    )

    private val openAppOnly = Regex(
        """^(?:open|launch|start|go to|go back to)\s+MovieMax$""",
        RegexOption.IGNORE_CASE,
    )

    private val playOnApp = Regex(
        """^(?:play|watch|open|put on|start|resume)\s+(.+?)\s+on\s+MovieMax$""",
        RegexOption.IGNORE_CASE,
    )

    private val searchFor = Regex(
        """^(?:search(?:\s+for)?|look up|look for)\s+(?:MovieMax\s+(?:for\s+)?)?(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    private val appThenQuery = Regex(
        """^MovieMax\s+(?:search\s+)?(?:for\s+)?(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    private val onApp = Regex(
        """^(.+?)\s+on\s+MovieMax$""",
        RegexOption.IGNORE_CASE,
    )

    private val leftoverCommand = Regex(
        """^(?:play|watch|open|launch|start|resume|search(?:\s+for)?|find|look up|look for)\s*$""",
        RegexOption.IGNORE_CASE,
    )

    private val leadingSearchFor = Regex(
        """^(?:search\s+for|look up|look for)\s+""",
        RegexOption.IGNORE_CASE,
    )

    fun pick(candidates: List<String>?): String {
        val texts = candidates.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
        if (texts.isEmpty()) return ""
        return texts
            .map(::normalize)
            .filter { it.isNotBlank() }
            .maxByOrNull { it.length }
            .orEmpty()
    }

    fun normalize(raw: String): String {
        if (raw.isBlank()) return ""
        var text = extraSpace.replace(raw.trim(), " ")
        val mentionedApp = appName.containsMatchIn(text)
        text = appName.replace(text, "MovieMax")
        text = assistantPrefix.replace(text, "")
        text = extraSpace.replace(text.trim(), " ")
        if (!mentionedApp) return text
        if (text.equals("MovieMax", ignoreCase = true) || openAppOnly.matches(text)) {
            return ""
        }
        text = playOnApp.replace(text) { it.groupValues[1] }
        text = onApp.replace(text) { it.groupValues[1] }
        text = searchFor.replace(text) { it.groupValues[1] }
        text = appThenQuery.replace(text) { it.groupValues[1] }
        text = leadingSearchFor.replace(text, "")
        text = appName.replace(text, " ")
        text = leftoverCommand.replace(text, "")
        return extraSpace.replace(text, " ")
            .trim(' ', ',', '.', '!', '?', '"', '\'', ':')
            .trim()
    }
}

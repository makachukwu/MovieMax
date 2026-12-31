package com.vgt.moviemax.tv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * On-device recommendation helper.
 *
 * The old version proxied OpenAI through the MovieMax backend. With no accounts
 * or backend, this matches the request to TMDB genres/search and returns picks.
 */
object MovieMaxAiClient {
    data class Recommendation(
        val title: String,
        val reason: String,
    )

    data class ChatResult(
        val reply: String? = null,
        val recommendations: List<Recommendation> = emptyList(),
        val error: String? = null,
    )

    private data class Mood(
        val genre: String?,
        val channelId: Int?,
        val label: String,
    )

    suspend fun chat(
        context: Context,
        message: String,
        historyContext: String? = null,
    ): ChatResult = withContext(Dispatchers.IO) {
        val trimmed = message.trim()
        if (trimmed.isEmpty()) {
            return@withContext ChatResult(error = "Tell me what you want to watch.")
        }

        val mood = detectMood(trimmed)
        val collected = ArrayList<Movie>()

        if (mood.genre != null) {
            val genre = mood.genre
            if (mood.channelId != null) {
                collected += fetchByGenre(genre, mood.channelId)
            } else {
                collected += coroutineScope {
                    val movies = async { fetchByGenre(genre, 1) }
                    val shows = async { fetchByGenre(genre, 2) }
                    interleave(movies.await(), shows.await())
                }
            }
        }

        if (collected.isEmpty()) {
            val term = searchTerm(trimmed)
            if (term.length >= 2) {
                collected += TmdbBrowseClient.searchMovies(term, page = 1, perPage = 12).orEmpty()
            }
        }

        if (collected.isEmpty()) {
            collected += coroutineScope {
                val movies = async { fetchPopular(1) }
                val shows = async { fetchPopular(2) }
                interleave(movies.await(), shows.await())
            }
        }

        val picks = collected
            .filter { !it.title.isNullOrBlank() }
            .distinctBy { (it.tmdbId ?: it.subjectId ?: it.title).toString() }
            .take(10)

        if (picks.isEmpty()) {
            return@withContext ChatResult(
                error = "No recommendations yet. Try a genre like comedy, horror, or sci-fi.",
            )
        }

        val recommendations = picks.map { movie ->
            Recommendation(
                title = TitleUtils.cleanTitle(movie.title) ?: movie.title.orEmpty(),
                reason = reasonFor(movie, mood, historyContext),
            )
        }
        ChatResult(
            reply = "Here are some ${mood.label} picks from TMDB.",
            recommendations = recommendations,
        )
    }

    suspend fun watchHistoryContext(context: Context): String? = withContext(Dispatchers.IO) {
        val unique = linkedSetOf<String>()
        for (item in LocalContentStore.fetchWatchHistory(context)) {
            val duration = item.watchDurationSeconds
            val progress = item.watchProgressSeconds
            if (duration > 0 && progress.toFloat() / duration >= 0.8f) {
                val title = TitleUtils.cleanTitle(item.title).orEmpty().ifBlank { item.title.orEmpty() }
                if (title.isNotBlank()) unique.add(title)
                if (unique.size >= 5) break
            }
        }
        unique.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    private suspend fun fetchByGenre(genre: String, channelId: Int): List<Movie> {
        return HomeContentManager.fetchFilteredContent(
            channelId = channelId,
            page = 1,
            perPage = 10,
            genre = genre,
        ).items
    }

    private suspend fun fetchPopular(channelId: Int): List<Movie> {
        return HomeContentManager.fetchFilteredContent(
            channelId = channelId,
            page = 1,
            perPage = 10,
        ).items
    }

    private fun reasonFor(movie: Movie, mood: Mood, historyContext: String?): String {
        val bits = ArrayList<String>()
        movie.releaseDate?.take(4)?.takeIf { it.isNotBlank() }?.let(bits::add)
        movie.rating?.takeIf { it > 0 }?.let { bits.add(String.format(Locale.US, "rated %.1f", it)) }
        val base = when {
            bits.isNotEmpty() -> "A ${mood.label} pick · ${bits.joinToString(" · ")}."
            else -> "A ${mood.label} recommendation."
        }
        val history = historyContext?.takeIf { it.isNotBlank() }
        return if (history != null) "$base Similar to what you've enjoyed: $history." else base
    }

    private fun detectMood(message: String): Mood {
        val text = message.lowercase(Locale.US)
        val wantsTv = listOf("series", "show", "shows", "tv").any { text.contains(it) }
        val wantsMovie = listOf("movie", "movies", "film", "films").any { text.contains(it) }
        val channel = when {
            wantsTv && !wantsMovie -> 2
            wantsMovie && !wantsTv -> 1
            else -> null
        }

        val genres = listOf(
            listOf("funny", "comedy", "laugh", "humor") to "Comedy",
            listOf("scary", "horror", "creepy", "spooky") to "Horror",
            listOf("action", "explosive", "adventure") to "Action",
            listOf("romantic", "romance", "love", "date night") to "Romance",
            listOf("sci-fi", "science fiction", "space") to "Sci-Fi",
            listOf("thriller", "suspense", "mystery") to "Thriller",
            listOf("anime", "animated", "animation") to "Animation",
            listOf("drama", "emotional", "sad") to "Drama",
            listOf("crime", "heist", "detective") to "Crime",
            listOf("documentary", "true story") to "Documentary",
            listOf("family", "kids", "children") to "Family",
            listOf("fantasy", "magic") to "Fantasy",
        )
        for ((keys, genre) in genres) {
            if (keys.any { text.contains(it) }) {
                val label = when (channel) {
                    2 -> "${genre.lowercase(Locale.US)} series"
                    1 -> "${genre.lowercase(Locale.US)} movie"
                    else -> genre.lowercase(Locale.US)
                }
                return Mood(genre = genre, channelId = channel, label = label)
            }
        }
        val label = when (channel) {
            2 -> "trending series"
            1 -> "trending movie"
            else -> "trending"
        }
        return Mood(genre = null, channelId = channel, label = label)
    }

    private fun searchTerm(message: String): String {
        val stopwords = setOf(
            "i", "want", "wanna", "watch", "something", "like", "a", "an", "the",
            "movie", "movies", "film", "films", "show", "shows", "series", "please",
            "recommend", "recommendations", "for", "me", "what", "should", "can",
            "you", "suggest", "some", "good", "great", "best", "tonight", "today",
            "mood", "in", "about", "with", "and", "or", "to", "of",
        )
        return message.lowercase(Locale.US)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotBlank() && it !in stopwords }
            .joinToString(" ")
    }

    private fun interleave(first: List<Movie>, second: List<Movie>): List<Movie> {
        val result = ArrayList<Movie>(first.size + second.size)
        val count = maxOf(first.size, second.size)
        for (index in 0 until count) {
            if (index < first.size) result.add(first[index])
            if (index < second.size) result.add(second[index])
        }
        return result
    }
}

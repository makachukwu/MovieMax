package com.vgt.moviemax.tv

import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** TMDB browse directly from the TV (Reborn-style). Does not depend on a legacy backend. */
object TmdbBrowseClient {
    private const val TAG = "TmdbBrowseClient"
    private const val TMDB_API = "https://api.themoviedb.org/3"
    private const val LANGUAGE = "en-US"
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val TMDB_BATCH_SIZE = 4

    private val movieGenreIds = mapOf(
        "action" to 28, "adventure" to 12, "animation" to 16, "biography" to 36,
        "comedy" to 35, "crime" to 80, "documentary" to 99, "drama" to 18,
        "family" to 10751, "fantasy" to 14, "history" to 36, "horror" to 27,
        "music" to 10402, "musical" to 10402, "mystery" to 9648, "romance" to 10749,
        "sci-fi" to 878, "sport" to 99, "thriller" to 53, "war" to 10752, "western" to 37,
    )

    private val tvGenreIds = mapOf(
        "action" to 10759, "adventure" to 10759, "animation" to 16, "comedy" to 35,
        "crime" to 80, "documentary" to 99, "drama" to 18, "family" to 10751,
        "fantasy" to 10765, "history" to 36, "horror" to 9648, "music" to 10402,
        "mystery" to 9648, "romance" to 10749, "sci-fi" to 10765, "thriller" to 9648,
        "war" to 10768, "western" to 37,
    )

    private val countryIso = mapOf(
        "united states" to "US", "united kingdom" to "GB", "korea" to "KR", "japan" to "JP",
        "bangladesh" to "BD", "china" to "CN", "egypt" to "EG", "france" to "FR",
        "germany" to "DE", "india" to "IN", "indonesia" to "ID", "iraq" to "IQ",
        "italy" to "IT", "ivory coast" to "CI", "kenya" to "KE", "lebanon" to "LB",
        "mexico" to "MX", "morocco" to "MA", "nigeria" to "NG", "pakistan" to "PK",
        "philippines" to "PH", "russia" to "RU", "saudi arabia" to "SA",
        "south africa" to "ZA", "spain" to "ES", "syria" to "SY", "thailand" to "TH",
        "malaysia" to "MY", "turkey" to "TR",
    )

    private data class HomeSectionSpec(
        val title: String,
        val tv: Boolean,
        val path: String? = null,
        val genre: String? = null,
        val country: String? = null,
        val limit: Int = 16,
    )

    /** Rows fetched directly from TMDB — not from the legacy backend. */
    private val homeSections = listOf(
        HomeSectionSpec("Trending Movies", tv = false, path = "/trending/movie/week"),
        HomeSectionSpec("Trending Series", tv = true, path = "/trending/tv/week"),
        HomeSectionSpec("Top 10 K-Drama", tv = true, country = "Korea", limit = 10),
        HomeSectionSpec("Top 10 C-Drama", tv = true, country = "China", limit = 10),
        HomeSectionSpec("Top 10 J-Drama", tv = true, country = "Japan", limit = 10),
        HomeSectionSpec("Top 10 Nollywood", tv = false, country = "Nigeria", limit = 10),
        HomeSectionSpec("Nollywood", tv = false, country = "Nigeria"),
        HomeSectionSpec("Action", tv = false, genre = "Action"),
        HomeSectionSpec("Thriller", tv = false, genre = "Thriller"),
        HomeSectionSpec("Horror", tv = false, genre = "Horror"),
        HomeSectionSpec("Comedy", tv = false, genre = "Comedy"),
        HomeSectionSpec("Romance", tv = false, genre = "Romance"),
        HomeSectionSpec("Sci-Fi", tv = false, genre = "Sci-Fi"),
        HomeSectionSpec("Crime", tv = false, genre = "Crime"),
        HomeSectionSpec("Animation", tv = false, genre = "Animation"),
    )

    fun isConfigured(): Boolean = BuildConfig.TMDB_API_KEY.trim().isNotBlank()

    suspend fun fetchHomeResponse(): HomeResponse? = withContext(Dispatchers.IO) {
        if (!isConfigured()) {
            Log.w(TAG, "TMDB_API_KEY missing — add to MovieMax-TV/local.properties")
            return@withContext null
        }

        try {
            coroutineScope {
                val sectionResults = fetchSectionsInBatches(homeSections)

                val sections = mutableListOf<OperatingItem>()
                val trendingMovies = sectionResults
                    .firstOrNull { (spec, _) -> spec.title == "Trending Movies" }
                    ?.second
                    .orEmpty()

                trendingMovies.firstOrNull()?.let { hero ->
                    sections.add(
                        OperatingItem(
                            type = "BANNER",
                            title = "Featured",
                            subjects = emptyList(),
                            banner = Banner(
                                items = listOf(
                                    BannerItem(
                                        title = hero.title,
                                        subjectId = hero.subjectId,
                                        detailPath = hero.detailPath,
                                        subject = hero,
                                        image = hero.cover,
                                    )
                                )
                            ),
                        )
                    )
                }

                var loadedRows = 0
                sectionResults.forEach { (spec, subjects) ->
                    if (subjects.isEmpty()) {
                        Log.w(TAG, "TMDB row empty: ${spec.title}")
                        return@forEach
                    }
                    loadedRows++
                    sections.add(
                        OperatingItem(
                            type = "SUBJECTS_MOVIE",
                            title = spec.title,
                            subjects = subjects,
                            banner = null,
                        )
                    )
                }

                if (sections.isEmpty()) {
                    Log.e(TAG, "TMDB homepage: all ${homeSections.size} rows failed")
                    return@coroutineScope null
                }
                Log.i(TAG, "TMDB homepage loaded ($loadedRows/${homeSections.size} rows, ${sections.size} sections)")
                HomeResponse(operatingList = sections)
            }
        } catch (error: Exception) {
            Log.w(TAG, "TMDB homepage failed", error)
            null
        }
    }

    suspend fun fetchFilterPageResult(
        channelId: Int,
        page: Int,
        perPage: Int,
        genre: String?,
        country: String?,
        year: String?,
    ): FilterPageResult? = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext null

        val tv = channelId != 1
        try {
            val path = if (hasDiscoverFilters(genre, country, year)) {
                buildDiscoverPath(tv, page, genre, country, year)
            } else if (tv) {
                "/tv/popular?page=$page"
            } else {
                "/movie/popular?page=$page"
            }

            val pageData = fetchSubjectsPage(path, tv = tv) ?: return@withContext null
            if (pageData.subjects.isEmpty()) return@withContext null

            FilterPageResult(
                items = pageData.subjects.take(perPage.coerceAtLeast(1)).map(HomeContentManager::mapToMovie),
                hasMore = pageData.hasMore,
            )
        } catch (error: Exception) {
            Log.w(TAG, "TMDB filter failed", error)
            null
        }
    }

    suspend fun searchMovies(
        query: String,
        page: Int = 1,
        perPage: Int = 24,
    ): List<Movie>? = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext null

        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return@withContext emptyList()

        try {
            val json = tmdbGet(
                "/search/multi",
                mapOf(
                    "query" to cleanQuery,
                    "page" to page.coerceAtLeast(1).toString(),
                    "include_adult" to "false",
                ),
            ) ?: return@withContext null

            val results = json.getAsJsonArray("results") ?: return@withContext emptyList()
            val limit = perPage.coerceAtLeast(1)
            val movies = ArrayList<Movie>(limit)
            for (element in results) {
                if (movies.size >= limit) break
                val item = element as? JsonObject ?: continue
                jsonMultiItemToSubject(item)?.let { HomeContentManager.mapToMovie(it) }?.let { movies.add(it) }
            }
            Log.d(TAG, "TMDB search q=\"$cleanQuery\" page=$page results=${movies.size}")
            movies
        } catch (error: Exception) {
            Log.w(TAG, "TMDB search failed q=\"$query\"", error)
            null
        }
    }

    suspend fun searchSuggestionTitles(
        query: String,
        perPage: Int = 10,
    ): List<String>? = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext null

        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return@withContext emptyList()

        try {
            val json = tmdbGet(
                "/search/multi",
                mapOf(
                    "query" to cleanQuery,
                    "page" to "1",
                    "include_adult" to "false",
                ),
            ) ?: return@withContext null

            val results = json.getAsJsonArray("results") ?: return@withContext emptyList()
            val limit = perPage.coerceAtLeast(1)
            val titles = linkedSetOf<String>()
            for (element in results) {
                if (titles.size >= limit) break
                val item = element as? JsonObject ?: continue
                jsonMultiItemToSubject(item)?.title?.trim()?.takeIf { it.isNotBlank() }?.let { titles.add(it) }
            }
            titles.toList()
        } catch (error: Exception) {
            Log.w(TAG, "TMDB suggest failed q=\"$query\"", error)
            null
        }
    }

    suspend fun fetchTrendingSearchTitles(limit: Int = 12): List<String>? = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext null

        try {
            val titles = linkedSetOf<String>()
            for (path in listOf("/trending/movie/week", "/trending/tv/week")) {
                val json = tmdbGet(path) ?: continue
                val results = json.getAsJsonArray("results") ?: continue
                for (element in results) {
                    if (titles.size >= limit) break
                    val item = element as? JsonObject ?: continue
                    val tv = path.contains("/tv/")
                    jsonItemToSubject(item, tv)?.title?.trim()?.takeIf { it.isNotBlank() }?.let { titles.add(it) }
                }
                if (titles.size >= limit) break
            }
            titles.toList().take(limit)
        } catch (error: Exception) {
            Log.w(TAG, "TMDB trending titles failed", error)
            null
        }
    }

    private fun jsonMultiItemToSubject(item: JsonObject): Subject? {
        return when (item.jsonString("media_type")) {
            "movie" -> jsonItemToSubject(item, tv = false)
            "tv" -> jsonItemToSubject(item, tv = true)
            else -> null
        }
    }

    data class BasicInfo(
        val title: String,
        val year: String?,
        val originalTitle: String?,
    )

    /** Lightweight title/year lookup used to match a TMDB title to MovieBox/Lookr. */
    suspend fun fetchBasicInfo(tmdbId: Int, tv: Boolean): BasicInfo? = withContext(Dispatchers.IO) {
        if (!isConfigured() || tmdbId <= 0) return@withContext null
        val path = if (tv) "/tv/$tmdbId" else "/movie/$tmdbId"
        val json = tmdbGet(path) ?: return@withContext null
        val title = (if (tv) json.jsonString("name") else json.jsonString("title"))
            ?: return@withContext null
        val release = if (tv) json.jsonString("first_air_date") else json.jsonString("release_date")
        val original = if (tv) json.jsonString("original_name") else json.jsonString("original_title")
        BasicInfo(
            title = title,
            year = release?.take(4),
            originalTitle = original?.takeIf { it.isNotBlank() },
        )
    }

    suspend fun fetchDetailsResponse(tmdbId: Int, tv: Boolean): DetailsResponse? = withContext(Dispatchers.IO) {
        if (!isConfigured() || tmdbId <= 0) return@withContext null

        try {
            val path = if (tv) "/tv/$tmdbId" else "/movie/$tmdbId"
            val json = tmdbGet(
                path,
                mapOf(
                    "append_to_response" to "credits,images,videos",
                    "include_image_language" to "en,null",
                ),
            ) ?: return@withContext null
            val title = if (tv) json.get("name")?.asString else json.get("title")?.asString
            if (title.isNullOrBlank()) return@withContext null

            val release = if (tv) json.get("first_air_date")?.asString else json.get("release_date")?.asString
            val poster = posterUrl(json.get("poster_path")?.asString)
            val backdrop = posterUrl(json.get("backdrop_path")?.asString, "w780")
            val genres = buildList {
                json.getAsJsonArray("genres")?.forEach { element ->
                    (element as? JsonObject)?.get("name")?.asString
                        ?.takeIf { it.isNotBlank() }
                        ?.let { add(it) }
                }
            }
            val trailerUrl = TrailerUrls.pickTmdbTrailerUrl(json.getAsJsonObject("videos"))

            val subject = DetailsSubject(
                subjectId = "tmdb:$tmdbId",
                tmdbId = tmdbId,
                subjectType = if (tv) 2 else 1,
                title = title,
                description = json.get("overview")?.asString,
                cover = poster?.let { Image(it) },
                backdrop = backdrop?.let { Image(it) },
                genre = genres,
                detailPath = "",
                releaseDate = release?.take(10),
                duration = if (tv) null else json.get("runtime")?.asInt,
                durationSeconds = if (tv) null else (json.get("runtime")?.asInt ?: 0) * 60,
                imdbRatingValue = json.get("vote_average")?.asDouble,
                imdbRate = json.get("vote_average")?.asDouble,
                countryName = "",
                tagline = json.get("tagline")?.asString,
                logo = pickLogoUrl(json)?.let { Image(it) },
                trailer = trailerUrl?.let { Trailer(videoAddress = VideoAddress(url = it)) },
            )

            val stars = buildList {
                json.getAsJsonObject("credits")?.getAsJsonArray("cast")?.forEach { element ->
                    val cast = element as? JsonObject ?: return@forEach
                    val name = cast.get("name")?.asString?.trim().orEmpty()
                    if (name.isEmpty()) return@forEach
                    add(CastMember(staffId = null, name = name, character = cast.get("character")?.asString))
                }
            }.take(12)

            val resource = if (!tv) {
                null
            } else {
                val seasons = buildList {
                    json.getAsJsonArray("seasons")?.forEach { element ->
                        val season = element as? JsonObject ?: return@forEach
                        val seasonNumber = season.get("season_number")?.asInt ?: return@forEach
                        val episodeCount = season.get("episode_count")?.asInt ?: return@forEach
                        if (seasonNumber <= 0 || episodeCount <= 0) return@forEach
                        add(ResourceSeason(season = seasonNumber, episodeCount = episodeCount, episodes = emptyList()))
                    }
                }
                Resource(seasons = seasons)
            }

            DetailsResponse(
                resData = DetailsResData(
                    subject = subject,
                    metadata = DetailsMetadata(
                        title = title,
                        description = subject.description,
                        image = poster ?: backdrop,
                    ),
                    resource = resource,
                    stars = stars,
                )
            )
        } catch (error: Exception) {
            Log.w(TAG, "TMDB details failed id=$tmdbId tv=$tv", error)
            null
        }
    }

    /** Episode names, overviews, and stills for one TV season. */
    suspend fun fetchSeasonEpisodes(tmdbId: Int, season: Int): List<MovieEpisode> =
        withContext(Dispatchers.IO) {
            if (!isConfigured() || tmdbId <= 0 || season <= 0) return@withContext emptyList()
            try {
                val json = tmdbGet("/tv/$tmdbId/season/$season") ?: return@withContext emptyList()
                val episodes = json.getAsJsonArray("episodes") ?: return@withContext emptyList()
                episodes.mapNotNull { element ->
                    val ep = element as? JsonObject ?: return@mapNotNull null
                    val number = ep.get("episode_number")?.asInt ?: return@mapNotNull null
                    if (number <= 0) return@mapNotNull null
                    MovieEpisode(
                        episode = number,
                        name = ep.get("name")?.asString?.takeIf { it.isNotBlank() },
                        overview = ep.get("overview")?.asString?.takeIf { it.isNotBlank() },
                        stillUrl = posterUrl(ep.get("still_path")?.asString, "w300"),
                    )
                }
            } catch (error: Exception) {
                Log.w(TAG, "TMDB season episodes failed id=$tmdbId season=$season", error)
                emptyList()
            }
        }

    /** "More like this" via TMDB recommendations, keyed by tmdb id. */
    suspend fun fetchSimilar(tmdbId: Int, tv: Boolean, limit: Int = 12): List<Movie> =
        withContext(Dispatchers.IO) {
            if (!isConfigured() || tmdbId <= 0) return@withContext emptyList()
            val base = if (tv) "/tv/$tmdbId/recommendations" else "/movie/$tmdbId/recommendations"
            try {
                val json = tmdbGet(base, mapOf("page" to "1")) ?: return@withContext emptyList()
                val results = json.getAsJsonArray("results") ?: return@withContext emptyList()
                val movies = ArrayList<Movie>(limit.coerceAtLeast(1))
                for (element in results) {
                    if (movies.size >= limit) break
                    val item = element as? JsonObject ?: continue
                    jsonItemToSubject(item, tv)?.let { HomeContentManager.mapToMovie(it) }?.let { movies.add(it) }
                }
                Log.d(TAG, "TMDB similar id=$tmdbId tv=$tv results=${movies.size}")
                movies
            } catch (error: Exception) {
                Log.w(TAG, "TMDB similar failed id=$tmdbId tv=$tv", error)
                emptyList()
            }
        }

    private suspend fun fetchSectionsInBatches(
        specs: List<HomeSectionSpec>,
    ): List<Pair<HomeSectionSpec, List<Subject>>> = coroutineScope {
        specs.chunked(TMDB_BATCH_SIZE).flatMap { batch ->
            batch.map { spec ->
                async {
                    try {
                        spec to fetchSectionSubjects(spec)
                    } catch (error: Exception) {
                        Log.w(TAG, "TMDB row failed: ${spec.title}", error)
                        spec to emptyList()
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun fetchSectionSubjects(spec: HomeSectionSpec): List<Subject> {
        val subjects = if (!spec.path.isNullOrBlank()) {
            fetchSubjects(spec.path, spec.tv)
        } else {
            fetchDiscoverSubjects(spec.tv, spec.genre, spec.country)
        }
        return subjects.take(spec.limit.coerceAtLeast(1))
    }

    private fun fetchDiscoverSubjects(tv: Boolean, genre: String?, country: String?): List<Subject> {
        val path = buildDiscoverPath(tv = tv, page = 1, genre = genre, country = country, year = null)
        return fetchSubjects(path, tv)
    }

    private fun hasDiscoverFilters(genre: String?, country: String?, year: String?): Boolean {
        return !genre.isNullOrBlank() || !country.isNullOrBlank() || !year.isNullOrBlank()
    }

    private fun buildDiscoverPath(
        tv: Boolean,
        page: Int,
        genre: String?,
        country: String?,
        year: String?,
    ): String {
        val params = mutableListOf(
            "page=$page",
            "sort_by=popularity.desc",
            "include_adult=false",
        )
        genreId(genre, tv)?.let { params.add("with_genres=$it") }
        countryIso[country?.trim()?.lowercase()]?.let { params.add("with_origin_country=$it") }
        year?.trim()?.toIntOrNull()?.let { value ->
            if (tv) params.add("first_air_date_year=$value") else params.add("primary_release_year=$value")
        }
        val base = if (tv) "/discover/tv" else "/discover/movie"
        return "$base?${params.joinToString("&")}"
    }

    private fun genreId(name: String?, tv: Boolean): Int? {
        if (name.isNullOrBlank()) return null
        val key = name.trim().lowercase().replace("film-noir", "crime").replace("reality-tv", "drama")
        return (if (tv) tvGenreIds else movieGenreIds)[key]
    }

    private data class SubjectsPage(
        val subjects: List<Subject>,
        val hasMore: Boolean,
    )

    private fun fetchSubjects(path: String, tv: Boolean): List<Subject> {
        return fetchSubjectsPage(path, tv)?.subjects.orEmpty()
    }

    /** TMDB discover/popular responses include 20 items per page — use total_pages for hasMore. */
    private fun fetchSubjectsPage(path: String, tv: Boolean): SubjectsPage? {
        val json = tmdbGet(path) ?: return null
        val results = json.getAsJsonArray("results") ?: return null
        val page = json.get("page")?.asInt ?: 1
        val totalPages = json.get("total_pages")?.asInt ?: page
        val subjects = mutableListOf<Subject>()
        results.forEach { element ->
            (element as? JsonObject)?.let { jsonItemToSubject(it, tv) }?.let { subjects.add(it) }
        }
        return SubjectsPage(subjects = subjects, hasMore = page < totalPages)
    }

    private fun jsonItemToSubject(item: JsonObject, tv: Boolean): Subject? {
        val tmdbId = item.get("id")?.takeIf { !it.isJsonNull }?.asInt ?: return null
        val title = if (tv) item.jsonString("name") else item.jsonString("title")
        if (title.isNullOrBlank()) return null

        val release = if (tv) item.jsonString("first_air_date") else item.jsonString("release_date")
        val poster = posterUrl(item.jsonString("poster_path"))
            ?: posterUrl(item.jsonString("backdrop_path"), "w780")
        val voteAverage = item.jsonDouble("vote_average")

        return Subject(
            subjectId = "tmdb:$tmdbId",
            tmdbId = tmdbId,
            subjectType = if (tv) 2 else 1,
            title = title,
            description = item.jsonString("overview"),
            cover = poster?.let { Image(it) },
            genre = emptyList(),
            detailPath = "",
            releaseDate = release?.take(10),
            duration = 0,
            durationSeconds = 0,
            imdbRate = voteAverage,
            imdbRatingValue = voteAverage,
            countryName = "",
        )
    }

    private fun JsonObject.jsonString(key: String): String? {
        val element = get(key) ?: return null
        if (element.isJsonNull) return null
        return runCatching { element.asString }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun JsonObject.jsonDouble(key: String): Double? {
        val element = get(key) ?: return null
        if (element.isJsonNull) return null
        return runCatching { element.asDouble }.getOrNull()
    }

    private fun posterUrl(path: String?, size: String = "w500"): String? {
        if (path.isNullOrBlank()) return null
        return "https://image.tmdb.org/t/p/$size$path"
    }

    private fun pickLogoUrl(json: JsonObject): String? {
        val logos = json.getAsJsonObject("images")?.getAsJsonArray("logos") ?: return null
        data class LogoCandidate(
            val path: String,
            val language: String?,
            val vote: Double,
        )

        val candidates = buildList {
            logos.forEach { element ->
                val logo = element as? JsonObject ?: return@forEach
                val path = logo.get("file_path")?.asString?.trim().orEmpty()
                if (path.isBlank() || path.endsWith(".svg", ignoreCase = true)) return@forEach
                add(
                    LogoCandidate(
                        path = path,
                        language = logo.get("iso_639_1")?.takeIf { !it.isJsonNull }?.asString,
                        vote = logo.get("vote_average")?.asDouble ?: 0.0,
                    )
                )
            }
        }
        if (candidates.isEmpty()) return null

        val best = candidates.maxWithOrNull(
            compareBy<LogoCandidate> {
                when (it.language?.lowercase()) {
                    "en" -> 3
                    null -> 2
                    else -> 1
                }
            }.thenByDescending { it.vote },
        ) ?: return null
        return posterUrl(best.path, "w500")
    }

    private fun tmdbGet(path: String, extraParams: Map<String, String> = emptyMap()): JsonObject? {
        val apiKey = BuildConfig.TMDB_API_KEY.trim()
        if (apiKey.isBlank()) return null

        val query = listOf(
            "api_key=${encode(apiKey)}",
            "language=$LANGUAGE",
        ) + extraParams.map { (key, value) -> "$key=${encode(value)}" }

        val normalizedPath = if (path.startsWith("/")) path else "/$path"
        val separator = if (normalizedPath.contains("?")) "&" else "?"
        val url = "$TMDB_API$normalizedPath$separator${query.joinToString("&")}"

        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            connect()
        }

        return try {
            if (connection.responseCode !in 200..299) {
                Log.w(TAG, "TMDB HTTP ${connection.responseCode} for $normalizedPath")
                null
            } else {
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                JsonParser.parseString(body).asJsonObject
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}

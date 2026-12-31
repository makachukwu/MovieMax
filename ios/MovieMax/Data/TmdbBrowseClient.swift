import Foundation

/// TMDB browse — direct against api.themoviedb.org.
enum TmdbBrowseClient {
    private static let language = "en-US"

    private static let movieGenreIds: [String: Int] = [
        "action": 28, "adventure": 12, "animation": 16, "biography": 36,
        "comedy": 35, "crime": 80, "documentary": 99, "drama": 18,
        "family": 10751, "fantasy": 14, "history": 36, "horror": 27,
        "music": 10402, "musical": 10402, "mystery": 9648, "romance": 10749,
        "sci-fi": 878, "sport": 99, "thriller": 53, "war": 10752, "western": 37,
    ]

    private static let tvGenreIds: [String: Int] = [
        "action": 10759, "adventure": 10759, "animation": 16, "comedy": 35,
        "crime": 80, "documentary": 99, "drama": 18, "family": 10751,
        "fantasy": 10765, "history": 36, "horror": 9648, "music": 10402,
        "mystery": 9648, "romance": 10749, "sci-fi": 10765, "thriller": 9648,
        "war": 10768, "western": 37,
    ]

    private static let countryIso: [String: String] = [
        "united states": "US", "united kingdom": "GB", "korea": "KR", "japan": "JP",
        "bangladesh": "BD", "china": "CN", "egypt": "EG", "france": "FR",
        "germany": "DE", "india": "IN", "indonesia": "ID", "iraq": "IQ",
        "italy": "IT", "ivory coast": "CI", "kenya": "KE", "lebanon": "LB",
        "mexico": "MX", "morocco": "MA", "nigeria": "NG", "pakistan": "PK",
        "philippines": "PH", "russia": "RU", "saudi arabia": "SA",
        "south africa": "ZA", "spain": "ES", "syria": "SY", "thailand": "TH",
        "malaysia": "MY", "turkey": "TR", "canada": "CA", "australia": "AU",
        "brazil": "BR",
    ]

    private struct HomeSectionSpec {
        let title: String
        let tv: Bool
        var path: String? = nil
        var genre: String? = nil
        var country: String? = nil
        /// Curated TMDB list id (e.g. Time Travel = 940).
        var listId: Int? = nil
        var limit: Int = 16
    }

    private static let homeSections: [HomeSectionSpec] = [
        .init(title: "Trending Movies", tv: false, path: "/trending/movie/week"),
        .init(title: "Trending Series", tv: true, path: "/trending/tv/week"),
        .init(title: "Upcoming Movies", tv: false, path: "/movie/upcoming"),
        .init(title: "Top Rated Movies", tv: false, path: "/movie/top_rated"),
        .init(title: "Airing Today", tv: true, path: "/tv/airing_today"),
        .init(title: "Top Rated Series", tv: true, path: "/tv/top_rated"),
        .init(title: "Top 10 K-Drama", tv: true, country: "Korea", limit: 10),
        .init(title: "Top 10 C-Drama", tv: true, country: "China", limit: 10),
        .init(title: "Top 10 J-Drama", tv: true, country: "Japan", limit: 10),
        .init(title: "Top 10 Nollywood", tv: false, country: "Nigeria", limit: 10),
        .init(title: "Nollywood", tv: false, country: "Nigeria"),
        .init(title: "Time Travel", tv: false, listId: 940),
        .init(title: "Action", tv: false, genre: "Action"),
        .init(title: "Thriller", tv: false, genre: "Thriller"),
        .init(title: "Horror", tv: false, genre: "Horror"),
        .init(title: "Comedy", tv: false, genre: "Comedy"),
        .init(title: "Romance", tv: false, genre: "Romance"),
        .init(title: "Sci-Fi", tv: false, genre: "Sci-Fi"),
        .init(title: "Crime", tv: false, genre: "Crime"),
        .init(title: "Animation", tv: false, genre: "Animation"),
        .init(title: "Anime", tv: true, genre: "Anime"),
        .init(title: "Period Drama", tv: false, genre: "Period Drama"),
        .init(title: "Period Drama Series", tv: true, genre: "Period Drama"),
    ]

    static var isConfigured: Bool {
        !AppConfig.tmdbAPIKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    static func fetchHomeSections() async -> [MediaSection] {
        guard isConfigured else { return [] }
        var sections: [MediaSection] = []
        await withTaskGroup(of: (Int, MediaSection?).self) { group in
            for (index, spec) in homeSections.enumerated() {
                group.addTask {
                    let items = await fetchSectionSubjects(spec)
                    guard !items.isEmpty else { return (index, nil) }
                    return (index, MediaSection(title: spec.title, type: "SUBJECTS_MOVIE", items: items))
                }
            }
            var ordered = Array(repeating: MediaSection?.none, count: homeSections.count)
            for await (index, section) in group {
                ordered[index] = section
            }
            sections = ordered.compactMap { $0 }
        }
        return sections
    }

    static func fetchHot() async -> (movies: [MediaItem], shows: [MediaItem]) {
        async let movies = fetchSubjects(path: "/trending/movie/week", tv: false)
        async let shows = fetchSubjects(path: "/trending/tv/week", tv: true)
        return (await movies, await shows)
    }

    static func fetchFilterPage(
        channelId: Int,
        page: Int,
        perPage: Int,
        genre: String?,
        country: String?,
        year: String?
    ) async -> (items: [MediaItem], hasMore: Bool)? {
        guard isConfigured else { return nil }
        if isTimeTravel(genre) {
            // Curated list: https://www.themoviedb.org/list/940-time-travel
            return await fetchListPage(listId: 940, page: page, perPage: perPage, year: year)
        }
        let tv = channelId != 1
        let path: String
        if hasDiscoverFilters(genre: genre, country: country, year: year) {
            path = buildDiscoverPath(tv: tv, page: page, genre: genre, country: country, year: year)
        } else if tv {
            path = "/tv/popular?page=\(max(page, 1))"
        } else {
            path = "/movie/popular?page=\(max(page, 1))"
        }
        guard let pageData = await fetchSubjectsPage(path: path, tv: tv) else { return nil }
        let items = Array(pageData.subjects.prefix(max(perPage, 1)))
        guard !items.isEmpty else { return nil }
        return (items, pageData.hasMore)
    }

    static func search(query: String, page: Int = 1, perPage: Int = 24) async -> [MediaItem]? {
        guard isConfigured else { return nil }
        let clean = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return [] }
        guard let json = await tmdbGet(
            "/search/multi",
            extra: [
                "query": clean,
                "page": "\(max(page, 1))",
                "include_adult": "false",
            ]
        ) else { return nil }
        let results = json["results"] as? [[String: Any]] ?? []
        var items: [MediaItem] = []
        for row in results {
            guard items.count < perPage else { break }
            if let item = parseMulti(row) { items.append(item) }
        }
        return items
    }

    static func suggestTitles(query: String, perPage: Int = 10) async -> [String]? {
        guard let items = await search(query: query, page: 1, perPage: perPage) else { return nil }
        var seen = Set<String>()
        return items.compactMap { item in
            let title = item.title.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !title.isEmpty, seen.insert(title).inserted else { return nil }
            return title
        }
    }

    static func trendingTitles(limit: Int = 12) async -> [String]? {
        guard isConfigured else { return nil }
        var titles: [String] = []
        var seen = Set<String>()
        for path in ["/trending/movie/week", "/trending/tv/week"] {
            let tv = path.contains("/tv/")
            for item in await fetchSubjects(path: path, tv: tv) {
                guard titles.count < limit else { break }
                let title = item.title.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !title.isEmpty, seen.insert(title).inserted else { continue }
                titles.append(title)
            }
            if titles.count >= limit { break }
        }
        return titles
    }

    /// TMDB recommendations / similar — used for detail "More Like This".
    static func fetchSimilar(tmdbId: Int, tv: Bool, limit: Int = 12) async -> [MediaItem]? {
        guard isConfigured, tmdbId > 0 else { return nil }
        let kind = tv ? "tv" : "movie"
        // Prefer recommendations; fall back to similar if empty.
        for endpoint in ["recommendations", "similar"] {
            let page = await fetchSubjectsPage(path: "/\(kind)/\(tmdbId)/\(endpoint)", tv: tv)
            let items = (page?.subjects ?? []).filter { $0.id != "tmdb:\(tmdbId)" && $0.id != "tmdb:tv:\(tmdbId)" && $0.id != "tmdb:movie:\(tmdbId)" }
            if !items.isEmpty {
                return Array(items.prefix(max(limit, 1)))
            }
        }
        return nil
    }

    /// Lightweight title/year lookup used to match a TMDB title to MovieBox/Lookr.
    static func fetchBasicInfo(tmdbId: Int, tv: Bool) async -> (title: String, year: String?, originalTitle: String?)? {
        guard isConfigured, tmdbId > 0 else { return nil }
        let path = tv ? "/tv/\(tmdbId)" : "/movie/\(tmdbId)"
        guard let json = await tmdbGet(path) else { return nil }
        let title = (tv ? JSONValue.string(json, "name") : JSONValue.string(json, "title")) ?? ""
        guard !title.isEmpty else { return nil }
        let date = tv ? JSONValue.string(json, "first_air_date") : JSONValue.string(json, "release_date")
        let original = tv ? JSONValue.string(json, "original_name") : JSONValue.string(json, "original_title")
        return (title, date.map { String($0.prefix(4)) }, original)
    }

    static func fetchDetails(tmdbId: Int, tv: Bool) async -> DetailResponse? {
        guard isConfigured, tmdbId > 0 else { return nil }
        let path = tv ? "/tv/\(tmdbId)" : "/movie/\(tmdbId)"
        guard let json = await tmdbGet(
            path,
            extra: [
                "append_to_response": "credits,images,videos",
                "include_image_language": "en,null",
            ]
        ) else { return nil }

        let title = (tv ? JSONValue.string(json, "name") : JSONValue.string(json, "title")) ?? ""
        guard !title.isEmpty else { return nil }
        let release = tv ? JSONValue.string(json, "first_air_date") : JSONValue.string(json, "release_date")
        let genres = ((json["genres"] as? [[String: Any]]) ?? []).compactMap { JSONValue.string($0, "name") }
        let cast = ((json["credits"] as? [String: Any])?["cast"] as? [[String: Any]] ?? []).prefix(12).compactMap { star -> CastMember? in
            let name = JSONValue.string(star, "name") ?? ""
            guard !name.isEmpty else { return nil }
            return CastMember(
                id: JSONValue.string(star, "id") ?? name,
                name: name,
                character: JSONValue.string(star, "character") ?? "",
                avatarUrl: imageURL(JSONValue.string(star, "profile_path"), size: "w185")
            )
        }

        var seasons: [SeasonInfo] = []
        if tv {
            let rawSeasons = (json["seasons"] as? [[String: Any]] ?? []).compactMap { season -> (Int, Int)? in
                let number = JSONValue.int(season, "season_number") ?? 0
                let count = JSONValue.int(season, "episode_count") ?? 0
                guard number > 0, count > 0 else { return nil }
                return (number, count)
            }
            seasons = await withTaskGroup(of: SeasonInfo?.self, returning: [SeasonInfo].self) { group in
                for (number, count) in rawSeasons {
                    group.addTask {
                        let episodes = await fetchSeasonEpisodes(tmdbId: tmdbId, season: number)
                        return SeasonInfo(season: number, episodeCount: max(count, episodes.count), episodes: episodes)
                    }
                }
                var collected: [SeasonInfo] = []
                for await season in group {
                    if let season { collected.append(season) }
                }
                return collected.sorted { $0.season < $1.season }
            }
        }

        let subject = SubjectDetail(
            subjectId: "tmdb:\(tv ? "tv" : "movie"):\(tmdbId)",
            subjectType: tv ? 2 : 1,
            title: title,
            description: JSONValue.string(json, "overview") ?? "",
            coverUrl: imageURL(JSONValue.string(json, "poster_path"))
                ?? imageURL(JSONValue.string(json, "backdrop_path"), size: "w780"),
            backdropUrl: imageURL(JSONValue.string(json, "backdrop_path"), size: "w1280")
                ?? imageURL(JSONValue.string(json, "backdrop_path"), size: "w780"),
            releaseDate: release.map { String($0.prefix(10)) },
            imdbRating: JSONValue.double(json, "vote_average") ?? 0,
            genres: genres,
            countryName: pickCountry(from: json, tv: tv),
            // Movies: runtime. TV: typical episode length (first episode_run_time).
            duration: tv
                ? (json["episode_run_time"] as? [Int])?.first
                : JSONValue.int(json, "runtime"),
            detailPath: "",
            tmdbId: tmdbId,
            trailerUrl: pickTrailerURL(from: json["videos"] as? [String: Any]),
            logoUrl: pickLogoURL(from: json["images"] as? [String: Any])
        )
        return DetailResponse(subject: subject, cast: Array(cast), seasons: seasons)
    }

    /// YouTube embed URL for in-app trailer playback (AVPlayer can't play youtube.com/watch).
    static func pickTrailerURL(from videos: [String: Any]?) -> String? {
        let results = videos?["results"] as? [[String: Any]] ?? []
        var ranked: [(score: Int, key: String)] = []
        for item in results {
            guard (JSONValue.string(item, "site") ?? "").lowercased() == "youtube",
                  let key = JSONValue.string(item, "key")?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !key.isEmpty
            else { continue }
            let kind = (JSONValue.string(item, "type") ?? "").lowercased()
            let official = (item["official"] as? Bool) == true ? 10 : 0
            let typeScore = kind == "trailer" ? 2 : (kind == "teaser" ? 1 : 0)
            ranked.append((official + typeScore, key))
        }
        guard let best = ranked.max(by: { $0.score < $1.score })?.key else { return nil }
        return youtubeEmbedURL(best)
    }

    static func youtubeEmbedURL(_ key: String) -> String {
        let origin = AppConfig.webBase.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? AppConfig.webBase
        // `origin` + playsinline are required for reliable WKWebView embeds (avoids 152/153).
        return "https://www.youtube.com/embed/\(key)?playsinline=1&rel=0&autoplay=1&modestbranding=1&enablejsapi=1&origin=\(origin)"
    }

    static func pickLogoURL(from images: [String: Any]?) -> String? {
        let logos = images?["logos"] as? [[String: Any]] ?? []
        struct Candidate { let path: String; let language: String?; let vote: Double }
        let candidates: [Candidate] = logos.compactMap { logo in
            guard let path = JSONValue.string(logo, "file_path"), !path.isEmpty,
                  !path.lowercased().hasSuffix(".svg")
            else { return nil }
            return Candidate(
                path: path,
                language: JSONValue.string(logo, "iso_639_1"),
                vote: JSONValue.double(logo, "vote_average") ?? 0
            )
        }
        guard !candidates.isEmpty else { return nil }
        let best = candidates.max { lhs, rhs in
            let lPng = lhs.path.lowercased().hasSuffix(".png") ? 2 : 0
            let rPng = rhs.path.lowercased().hasSuffix(".png") ? 2 : 0
            let lScore = (lhs.language?.lowercased() == "en" ? 3 : (lhs.language == nil ? 2 : 1)) + lPng
            let rScore = (rhs.language?.lowercased() == "en" ? 3 : (rhs.language == nil ? 2 : 1)) + rPng
            if lScore != rScore { return lScore < rScore }
            return lhs.vote < rhs.vote
        }
        guard let best else { return nil }
        // Prefer original for crisp transparent logos.
        return imageURL(best.path, size: "w500")
            ?? imageURL(best.path, size: "original")
    }

    static func pickCountry(from json: [String: Any], tv: Bool) -> String? {
        if tv {
            let countries = json["origin_country"] as? [String] ?? []
            return countries.first
        }
        let countries = json["production_countries"] as? [[String: Any]] ?? []
        return countries.first.flatMap { JSONValue.string($0, "name") ?? JSONValue.string($0, "iso_3166_1") }
    }

    static func normalizeTrailerURL(_ raw: String?) -> String? {
        guard let raw = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else { return nil }
        let lower = raw.lowercased()
        if lower.contains("youtube.com/embed/") { return raw }
        if let range = lower.range(of: "youtube.com/watch") {
            _ = range
            if let components = URLComponents(string: raw),
               let key = components.queryItems?.first(where: { $0.name == "v" })?.value,
               !key.isEmpty {
                return youtubeEmbedURL(key)
            }
        }
        if lower.contains("youtu.be/"),
           let key = URL(string: raw)?.lastPathComponent, !key.isEmpty {
            return youtubeEmbedURL(key)
        }
        return raw
    }

    /// Person filmography for cast catalog (TMDB `/person/{id}/combined_credits`).
    static func fetchPersonCredits(personId: Int) async -> [MediaItem] {
        guard isConfigured, personId > 0 else { return [] }
        guard let json = await tmdbGet("/person/\(personId)/combined_credits") else { return [] }
        let cast = json["cast"] as? [[String: Any]] ?? []
        var seen = Set<String>()
        var items: [MediaItem] = []
        for entry in cast {
            let mediaType = (JSONValue.string(entry, "media_type") ?? "").lowercased()
            let tv = mediaType == "tv"
            guard mediaType == "movie" || tv else { continue }
            guard let item = parseItem(entry, tv: tv) else { continue }
            guard seen.insert(item.id).inserted else { continue }
            items.append(item)
        }
        return items.sorted {
            ($0.imdbRating ?? 0) > ($1.imdbRating ?? 0)
        }
    }

    // MARK: - Private

    private static func fetchSeasonEpisodes(tmdbId: Int, season: Int) async -> [EpisodeInfo] {
        guard let json = await tmdbGet("/tv/\(tmdbId)/season/\(season)") else { return [] }
        let episodes = json["episodes"] as? [[String: Any]] ?? []
        return episodes.compactMap { item -> EpisodeInfo? in
            let number = JSONValue.int(item, "episode_number") ?? 0
            guard number > 0 else { return nil }
            return EpisodeInfo(
                episode: number,
                title: JSONValue.string(item, "name"),
                description: JSONValue.string(item, "overview"),
                stillUrl: imageURL(JSONValue.string(item, "still_path"), size: "w300"),
                airDate: JSONValue.string(item, "air_date").map { String($0.prefix(10)) }
            )
        }
    }

    private static func fetchSectionSubjects(_ spec: HomeSectionSpec) async -> [MediaItem] {
        let items: [MediaItem]
        if let listId = spec.listId {
            items = await fetchListPage(listId: listId, page: 1, perPage: max(spec.limit, 1), year: nil)?.items ?? []
        } else if let path = spec.path, !path.isEmpty {
            items = await fetchSubjects(path: path, tv: spec.tv)
        } else {
            let path = buildDiscoverPath(tv: spec.tv, page: 1, genre: spec.genre, country: spec.country, year: nil)
            items = await fetchSubjects(path: path, tv: spec.tv)
        }
        return Array(items.prefix(max(spec.limit, 1)))
    }

    /// TMDB curated list — https://www.themoviedb.org/list/{id}
    private static func fetchListPage(
        listId: Int,
        page: Int,
        perPage: Int,
        year: String?
    ) async -> (items: [MediaItem], hasMore: Bool)? {
        guard listId > 0 else { return nil }
        // Prefer paginated list endpoint; fall back to full `items` payload.
        if let json = await tmdbGet("/list/\(listId)", extra: ["page": "\(max(page, 1))"]) {
            let rows = (json["items"] as? [[String: Any]])
                ?? (json["results"] as? [[String: Any]])
                ?? []
            let parsed = rows.compactMap(parseListItem).filter { matchesYear($0, year: year) }
            let totalPages = JSONValue.int(json, "total_pages")
            if let totalPages {
                let items = Array(parsed.prefix(max(perPage, 1)))
                guard !items.isEmpty || page == 1 else { return nil }
                return (items, max(page, 1) < totalPages)
            }
            // Older list responses return the full collection once — page locally.
            return paginate(parsed, page: page, perPage: perPage)
        }
        return nil
    }

    private static func paginate(
        _ all: [MediaItem],
        page: Int,
        perPage: Int
    ) -> (items: [MediaItem], hasMore: Bool)? {
        let size = max(perPage, 1)
        let start = (max(page, 1) - 1) * size
        guard start < all.count else { return page == 1 ? ([], false) : nil }
        let slice = Array(all[start..<min(start + size, all.count)])
        return (slice, start + size < all.count)
    }

    private static func matchesYear(_ item: MediaItem, year: String?) -> Bool {
        guard let year, !year.isEmpty else { return true }
        return item.year == year
    }

    private static func parseListItem(_ json: [String: Any]) -> MediaItem? {
        let mediaType = JSONValue.string(json, "media_type")?.lowercased()
        if mediaType == "tv" { return parseItem(json, tv: true) }
        if mediaType == "movie" { return parseItem(json, tv: false) }
        // Legacy list items are movies without media_type.
        if JSONValue.string(json, "title") != nil { return parseItem(json, tv: false) }
        if JSONValue.string(json, "name") != nil { return parseItem(json, tv: true) }
        return nil
    }

    private static func fetchSubjects(path: String, tv: Bool) async -> [MediaItem] {
        await fetchSubjectsPage(path: path, tv: tv)?.subjects ?? []
    }

    private static func fetchSubjectsPage(path: String, tv: Bool) async -> (subjects: [MediaItem], hasMore: Bool)? {
        guard let json = await tmdbGet(path) else { return nil }
        let results = json["results"] as? [[String: Any]] ?? []
        let page = JSONValue.int(json, "page") ?? 1
        let totalPages = JSONValue.int(json, "total_pages") ?? page
        let subjects = results.compactMap { parseItem($0, tv: tv) }
        return (subjects, page < totalPages)
    }

    private static func parseMulti(_ json: [String: Any]) -> MediaItem? {
        switch JSONValue.string(json, "media_type") {
        case "movie": return parseItem(json, tv: false)
        case "tv": return parseItem(json, tv: true)
        default: return nil
        }
    }

    private static func parseItem(_ json: [String: Any], tv: Bool) -> MediaItem? {
        let tmdbId = JSONValue.int(json, "id") ?? 0
        guard tmdbId > 0 else { return nil }
        let title = (tv ? JSONValue.string(json, "name") : JSONValue.string(json, "title")) ?? ""
        guard !title.isEmpty else { return nil }
        let release = tv ? JSONValue.string(json, "first_air_date") : JSONValue.string(json, "release_date")
        let poster = imageURL(JSONValue.string(json, "poster_path"))
            ?? imageURL(JSONValue.string(json, "backdrop_path"), size: "w780")
        return MediaItem(
            id: "tmdb:\(tv ? "tv" : "movie"):\(tmdbId)",
            title: title,
            coverUrl: poster,
            type: tv ? 2 : 1,
            detailPath: "",
            year: release.map { String($0.prefix(4)) },
            imdbRating: JSONValue.double(json, "vote_average")
        )
    }

    private static func hasDiscoverFilters(genre: String?, country: String?, year: String?) -> Bool {
        !(genre?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
            || !(country?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
            || !(year?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
    }

    private static func buildDiscoverPath(
        tv: Bool,
        page: Int,
        genre: String?,
        country: String?,
        year: String?
    ) -> String {
        var params = [
            "page=\(max(page, 1))",
            "sort_by=popularity.desc",
            "include_adult=false",
        ]
        if isPeriodDrama(genre) {
            // TMDB keyword "period drama" — https://www.themoviedb.org/keyword/15060-period-drama
            params.append("with_keywords=15060")
            params.append("with_genres=18") // Drama
        } else if isAnime(genre) {
            // TMDB keyword "anime" — https://www.themoviedb.org/keyword/210024-anime
            params.append("with_keywords=210024")
            params.append("with_genres=16") // Animation
        } else if let genreId = genreId(genre, tv: tv) {
            params.append("with_genres=\(genreId)")
        }
        if let country,
           let iso = countryIso[country.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()] {
            params.append("with_origin_country=\(iso)")
        }
        if let year, let value = Int(year.trimmingCharacters(in: .whitespacesAndNewlines)) {
            params.append(tv ? "first_air_date_year=\(value)" : "primary_release_year=\(value)")
        }
        let base = tv ? "/discover/tv" : "/discover/movie"
        return "\(base)?\(params.joined(separator: "&"))"
    }

    private static func isPeriodDrama(_ name: String?) -> Bool {
        guard let key = name?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(), !key.isEmpty else {
            return false
        }
        return key == "period drama" || key == "period-drama" || key == "perioddrama"
    }

    private static func isAnime(_ name: String?) -> Bool {
        guard let key = name?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(), !key.isEmpty else {
            return false
        }
        return key == "anime"
    }

    private static func isTimeTravel(_ name: String?) -> Bool {
        guard let key = name?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(), !key.isEmpty else {
            return false
        }
        return key == "time travel" || key == "time-travel" || key == "timetravel"
    }

    private static func genreId(_ name: String?, tv: Bool) -> Int? {
        guard var key = name?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(), !key.isEmpty else {
            return nil
        }
        if isPeriodDrama(key) || isTimeTravel(key) || isAnime(key) { return nil }
        key = key.replacingOccurrences(of: "film-noir", with: "crime")
            .replacingOccurrences(of: "reality-tv", with: "drama")
        return (tv ? tvGenreIds : movieGenreIds)[key]
    }

    private static func imageURL(_ path: String?, size: String = "w500") -> String? {
        guard let path, !path.isEmpty else { return nil }
        return "\(AppConfig.tmdbImageBase)/\(size)\(path)"
    }

    private static func tmdbGet(_ path: String, extra: [String: String] = [:]) async -> [String: Any]? {
        let key = AppConfig.tmdbAPIKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else { return nil }

        let normalized = path.hasPrefix("/") ? path : "/\(path)"
        var pairs = [
            "api_key=\(key.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? key)",
            "language=\(language)",
        ]
        for (name, value) in extra {
            let encoded = value.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? value
            pairs.append("\(name)=\(encoded)")
        }
        let separator = normalized.contains("?") ? "&" : "?"
        guard let url = URL(string: "\(AppConfig.tmdbAPI)\(normalized)\(separator)\(pairs.joined(separator: "&"))") else {
            return nil
        }

        var request = URLRequest(url: url)
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.timeoutInterval = 20
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
                return nil
            }
            return try JSONSerialization.jsonObject(with: data) as? [String: Any]
        } catch {
            return nil
        }
    }
}

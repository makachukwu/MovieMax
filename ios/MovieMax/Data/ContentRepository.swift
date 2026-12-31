import Foundation

/// Catalog and detail data comes directly from TMDB.
///
/// There is no MovieMax catalog API fallback. Stream resolution is handled
/// separately by `WatchRepository`.
struct ContentRepository {
    func homepage() async throws -> [MediaSection] {
        await TmdbBrowseClient.fetchHomeSections()
    }

    func hot() async throws -> (movies: [MediaItem], shows: [MediaItem]) {
        await TmdbBrowseClient.fetchHot()
    }

    func filter(
        page: Int = 1,
        perPage: Int = 24,
        channelId: Int = 1,
        country: String? = nil,
        genre: String? = nil,
        year: String? = nil
    ) async throws -> (items: [MediaItem], hasMore: Bool) {
        await TmdbBrowseClient.fetchFilterPage(
            channelId: channelId,
            page: page,
            perPage: perPage,
            genre: genre,
            country: country,
            year: year
        ) ?? (items: [], hasMore: false)
    }

    /// Related titles for the detail page (TMDB recommendations, else genre filter).
    func moreLikeThis(for subject: SubjectDetail, limit: Int = 12) async -> [MediaItem] {
        let excludeId = subject.subjectId
        let tv = subject.subjectType == 2
        let tmdbId = subject.tmdbId
            ?? StreamTmdbIds.parse(excludeId)

        if let tmdbId,
           let similar = await TmdbBrowseClient.fetchSimilar(tmdbId: tmdbId, tv: tv, limit: limit),
           !similar.isEmpty {
            return similar.filter { $0.id != excludeId }
        }

        let channelId = tv ? 2 : 1
        let page = (try? await filter(
            page: 1,
            perPage: limit + 4,
            channelId: channelId,
            country: subject.countryName,
            genre: subject.genres.first,
            year: nil
        )) ?? (items: [], hasMore: false)
        return page.items
            .filter { $0.id != excludeId }
            .prefix(limit)
            .map { $0 }
    }

    func popularTerms() async throws -> [String] {
        await TmdbBrowseClient.trendingTitles(limit: 12) ?? []
    }

    func search(query: String, page: Int = 1) async throws -> [MediaItem] {
        await TmdbBrowseClient.search(query: query, page: page) ?? []
    }

    func suggestTerms(keyword: String) async throws -> [String] {
        await TmdbBrowseClient.suggestTitles(query: keyword) ?? []
    }

    func detail(detailPath: String?, subjectId: String?, mediaType: Int = 0) async throws -> DetailResponse? {
        guard let subjectId,
              let tmdbId = StreamTmdbIds.parse(subjectId)
        else { return nil }

        let encodedTV = StreamTmdbIds.isTV(subjectId)
        let tv = mediaType == 2 || encodedTV == true
        if let tmdb = await TmdbBrowseClient.fetchDetails(tmdbId: tmdbId, tv: tv) {
            return tmdb
        }
        // Fallback flip if type was wrong/unknown.
        if mediaType == 0, encodedTV == nil {
            return await TmdbBrowseClient.fetchDetails(tmdbId: tmdbId, tv: !tv)
        }
        return nil
    }

}

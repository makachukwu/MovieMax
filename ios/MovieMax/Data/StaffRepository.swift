import Foundation

struct StaffFilmographyPage {
    var items: [MediaItem]
    var hasMore: Bool
}

struct StaffRepository {
    /// Filmography for a TMDB cast member.
    func filmography(staffId: String, page: Int = 1) async -> StaffFilmographyPage {
        let trimmed = staffId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, page == 1, let tmdbId = Int(trimmed), tmdbId > 0 else {
            return StaffFilmographyPage(items: [], hasMore: false)
        }
        let items = await TmdbBrowseClient.fetchPersonCredits(personId: tmdbId)
        return StaffFilmographyPage(items: items, hasMore: false)
    }
}

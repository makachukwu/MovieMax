import Foundation

@MainActor
final class AppState: ObservableObject {
    @Published var path: [Route] = []
    @Published var toast: String?
    /// Bottom tab index — Home 0, Explore 1, Live 2, My List 3, Profile 4.
    @Published var selectedTab: Int = 0
    /// When true, Explore should focus its search field (home search button).
    @Published var focusExploreSearch = false

    enum Route: Hashable {
        case detail(subjectId: String, detailPath: String, title: String, cover: String, mediaType: Int)
        case watch(subjectId: String, detailPath: String, title: String, season: Int, episode: Int, poster: String, mediaType: Int, restart: Bool)
        case livePlayer(LiveMatch)
        case offlineWatch(DownloadItem)
        case trailer(title: String, url: String)
        case search(query: String)
        case category(title: String, channelId: Int, genre: String?)
        case myList
        case ai
        case downloads
        case staff(staffId: String, name: String, avatar: String)
        case settings
    }

    func openDetail(_ item: MediaItem) {
        path.append(.detail(
            subjectId: item.id,
            detailPath: item.detailPath ?? "",
            title: item.title,
            cover: item.coverUrl ?? "",
            mediaType: item.type
        ))
    }

    func openStaff(_ member: CastMember) {
        let id = member.id.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !id.isEmpty, !id.hasPrefix("cast-") else { return }
        path.append(.staff(staffId: id, name: member.name, avatar: member.avatarUrl ?? ""))
    }

    func openTrailer(title: String, url: String) {
        let trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        path.append(.trailer(title: title, url: trimmed))
    }

    func showToast(_ message: String) {
        toast = message
        Task {
            try? await Task.sleep(nanoseconds: 2_500_000_000)
            if toast == message { toast = nil }
        }
    }

    func openExploreSearch() {
        selectedTab = 1
        focusExploreSearch = true
    }

    func openWatch(
        subjectId: String,
        detailPath: String,
        title: String,
        season: Int = 0,
        episode: Int = 0,
        poster: String = "",
        mediaType: Int = 0,
        restart: Bool = false
    ) {
        path.append(.watch(
            subjectId: subjectId,
            detailPath: detailPath,
            title: title,
            season: season,
            episode: episode,
            poster: poster,
            mediaType: mediaType,
            restart: restart
        ))
    }
}

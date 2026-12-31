import Foundation

extension Notification.Name {
    static let movieMaxLibraryDidChange = Notification.Name("MovieMaxLibraryDidChange")
}

/// Device-local My List, watch history, and playback progress.
///
/// No account, database, or network round-trip is involved. Data lives in a
/// small JSON file in Application Support so it survives app launches.
struct LibraryRepository {
    private let store = LocalLibraryStore.shared

    func myList() async -> [MediaItem] {
        await store.myList()
    }

    func watchHistory() async -> [MediaItem] {
        await store.watchHistory()
    }

    func continueWatching() async -> [MediaItem] {
        await store.continueWatching()
    }

    func isInMyList(mediaId: String) async -> Bool {
        await store.isInMyList(mediaId: mediaId)
    }

    func addToMyList(item: MediaItem) async -> Bool {
        await store.addToMyList(item)
    }

    func removeFromMyList(mediaId: String) async -> Bool {
        await store.removeFromMyList(mediaId: mediaId)
    }

    func upsertWatchHistory(
        item: MediaItem,
        season: Int,
        episode: Int,
        progressSeconds: Int,
        durationSeconds: Int
    ) async -> Bool {
        await store.upsertWatchHistory(
            item: item,
            season: season,
            episode: episode,
            progressSeconds: progressSeconds,
            durationSeconds: durationSeconds
        )
    }

    func latestHistory(mediaId: String) async -> MediaItem? {
        await store.latestHistory(mediaId: mediaId)
    }
}

actor LocalLibraryStore {
    static let shared = LocalLibraryStore()

    private struct ListEntry: Codable {
        var item: MediaItem
        var addedAt: Date
    }

    private struct HistoryEntry: Codable {
        var item: MediaItem
        var season: Int
        var episode: Int
        var watchedAt: Date
    }

    private struct Snapshot: Codable {
        var list: [ListEntry] = []
        var history: [HistoryEntry] = []
    }

    private let fileURL: URL
    private var snapshot: Snapshot?

    init() {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        let directory = base.appendingPathComponent("MovieMax", isDirectory: true)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        fileURL = directory.appendingPathComponent("library.json")
    }

    // MARK: - Reading

    func myList() -> [MediaItem] {
        var seen = Set<String>()
        return current
            .list
            .sorted { $0.addedAt > $1.addedAt }
            .compactMap { entry in
                guard seen.insert(entry.item.id).inserted else { return nil }
                return entry.item
            }
    }

    func watchHistory() -> [MediaItem] {
        let latestByMedia = Dictionary(grouping: current.history) { $0.item.id }
            .compactMapValues { entries in
                entries.max { $0.watchedAt < $1.watchedAt }
            }
        return latestByMedia.values
            .sorted { $0.watchedAt > $1.watchedAt }
            .map(\.item)
    }

    func continueWatching() -> [MediaItem] {
        watchHistory().filter(\.isContinueWatching)
    }

    func isInMyList(mediaId: String) -> Bool {
        current.list.contains { $0.item.id == mediaId }
    }

    func latestHistory(mediaId: String) -> MediaItem? {
        current.history
            .filter { $0.item.id == mediaId }
            .max { $0.watchedAt < $1.watchedAt }?
            .item
    }

    // MARK: - Writing

    @discardableResult
    func addToMyList(_ item: MediaItem) -> Bool {
        var next = current
        next.list.removeAll { $0.item.id == item.id }
        next.list.insert(ListEntry(item: item, addedAt: Date()), at: 0)
        if next.list.count > 200 {
            next.list = Array(next.list.prefix(200))
        }
        persist(next)
        return true
    }

    @discardableResult
    func removeFromMyList(mediaId: String) -> Bool {
        var next = current
        next.list.removeAll { $0.item.id == mediaId }
        persist(next)
        return true
    }

    @discardableResult
    func upsertWatchHistory(
        item: MediaItem,
        season: Int,
        episode: Int,
        progressSeconds: Int,
        durationSeconds: Int
    ) -> Bool {
        var next = current
        var updated = item
        updated.season = season
        updated.episode = episode
        updated.progressSeconds = max(0, progressSeconds)
        updated.durationSeconds = max(0, durationSeconds)

        let entry = HistoryEntry(
            item: updated,
            season: season,
            episode: episode,
            watchedAt: Date()
        )

        if let index = next.history.firstIndex(where: {
            $0.item.id == item.id && $0.season == season && $0.episode == episode
        }) {
            next.history[index] = entry
        } else {
            next.history.insert(entry, at: 0)
        }
        if next.history.count > 500 {
            next.history = Array(next.history.prefix(500))
        }
        persist(next)
        return true
    }

    // MARK: - Storage

    private var current: Snapshot {
        if let snapshot { return snapshot }
        if let data = try? Data(contentsOf: fileURL),
           let decoded = try? JSONDecoder().decode(Snapshot.self, from: data) {
            snapshot = decoded
            return decoded
        }
        let empty = Snapshot()
        snapshot = empty
        return empty
    }

    private func persist(_ next: Snapshot) {
        snapshot = next
        guard let data = try? JSONEncoder().encode(next) else { return }
        try? data.write(to: fileURL, options: .atomic)
        NotificationCenter.default.post(name: .movieMaxLibraryDidChange, object: nil)
    }
}

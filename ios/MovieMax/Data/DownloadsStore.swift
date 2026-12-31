import Foundation
import Combine

@MainActor
final class DownloadsStore: ObservableObject {
    static let shared = DownloadsStore()

    @Published private(set) var items: [DownloadItem] = []

    private let defaultsKey = "moviemax.downloads"
    private var tasks: [String: URLSessionDownloadTask] = [:]
    private var progressObservers: [String: NSKeyValueObservation] = [:]
    private var pausingIds: Set<String> = []
    private var cancellingIds: Set<String> = []

    private init() {
        items = load()
        for index in items.indices where items[index].status == .running || items[index].status == .pending {
            items[index].status = .paused
        }
        save()
    }

    var downloadsDirectory: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Downloads", isDirectory: true)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    func movieItems(matching query: String = "") -> [DownloadItem] {
        filtered(query).filter { !$0.isSeriesEpisode }
            .sorted { $0.addedAt > $1.addedAt }
    }

    func seriesGroups(matching query: String = "") -> [(contentId: String, title: String, posterUrl: String?, episodes: [DownloadItem])] {
        let series = filtered(query).filter(\.isSeriesEpisode)
        var map: [String: [DownloadItem]] = [:]
        for item in series {
            map[item.contentId, default: []].append(item)
        }
        return map.map { id, eps in
            let sorted = eps.sorted {
                if $0.season != $1.season { return $0.season < $1.season }
                return $0.episode < $1.episode
            }
            let first = sorted[0]
            return (id, first.title, first.posterUrl, sorted)
        }
        .sorted { $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedAscending }
    }

    func episodes(for contentId: String) -> [DownloadItem] {
        items.filter { $0.contentId == contentId && $0.isSeriesEpisode }
            .sorted {
                if $0.season != $1.season { return $0.season < $1.season }
                return $0.episode < $1.episode
            }
    }

    func hasDownload(contentId: String, season: Int, episode: Int) -> Bool {
        items.contains {
            $0.contentId == contentId && $0.season == season && $0.episode == episode && $0.status != .failed
        }
    }

    func start(
        contentId: String,
        title: String,
        detailPath: String?,
        season: Int,
        episode: Int,
        posterUrl: String?,
        subjectType: Int,
        source: VideoSource,
        captions: [CaptionTrack] = []
    ) async throws {
        if hasDownload(contentId: contentId, season: season, episode: episode) { return }
        guard let offlineURL = source.preferredOfflineURL, let remote = URL(string: offlineURL) else {
            throw APIError.message("No offline-capable source available")
        }

        let safe = safeTitle(title)
        let fileName = buildFileName(safe, season: season, episode: episode, resolution: source.resolution)
        let offlineSubs = await downloadCaptions(captions, safeTitle: safe, season: season, episode: episode)
        let item = DownloadItem(
            id: UUID().uuidString,
            contentId: contentId,
            title: title,
            posterUrl: posterUrl,
            detailPath: detailPath,
            season: season,
            episode: episode,
            resolution: source.resolution,
            fileName: fileName,
            subjectType: subjectType,
            addedAt: Date().timeIntervalSince1970,
            status: .pending,
            progress: 0,
            localPath: nil,
            errorMessage: nil,
            totalBytes: source.size > 0 ? source.size : nil,
            remoteUrl: offlineURL,
            requestHeaders: source.headers,
            subtitles: offlineSubs
        )
        upsert(item)
        enqueue(item: item, remote: remote, headers: source.headers, resumeData: nil)
    }

    /// Queue every episode in a season at the preferred resolution (Flutter/Android parity).
    @discardableResult
    func startSeasonBatch(
        contentId: String,
        title: String,
        detailPath: String?,
        posterUrl: String?,
        subjectType: Int,
        season: Int,
        episodeCount: Int,
        preferredResolution: String
    ) async -> Int {
        var queued = 0
        for episode in 1...max(episodeCount, 0) {
            if hasDownload(contentId: contentId, season: season, episode: episode) { continue }
            do {
                let files = try await WatchRepository().getMediaFiles(
                    subjectId: contentId,
                    detailPath: detailPath,
                    season: season,
                    episode: episode,
                    tmdbId: StreamTmdbIds.parse(contentId),
                    tv: true,
                    forDownload: true
                )
                let sources = files?.offlineDownloadSources ?? []
                let source = sources.first(where: { $0.resolution == preferredResolution })
                    ?? sources.first
                guard let source else { continue }
                try await start(
                    contentId: contentId,
                    title: title,
                    detailPath: detailPath,
                    season: season,
                    episode: episode,
                    posterUrl: posterUrl,
                    subjectType: subjectType,
                    source: source,
                    captions: files?.captions ?? []
                )
                queued += 1
            } catch {
                continue
            }
            try? await Task.sleep(nanoseconds: 400_000_000)
        }
        return queued
    }

    func pause(_ item: DownloadItem) {
        guard item.status == .running || item.status == .pending else { return }
        guard let task = tasks[item.id] else {
            update(item.id) { $0.status = .paused }
            return
        }
        pausingIds.insert(item.id)
        progressObservers[item.id] = nil
        task.cancel(byProducingResumeData: { [weak self] data in
            Task { @MainActor in
                guard let self else { return }
                if let data {
                    self.writeResumeData(data, for: item.id)
                }
                self.tasks[item.id] = nil
                self.update(item.id) {
                    $0.status = .paused
                    $0.errorMessage = nil
                }
                self.pausingIds.remove(item.id)
            }
        })
    }

    func resume(_ item: DownloadItem) {
        guard item.status == .paused || item.status == .failed else { return }
        if let resumeData = readResumeData(for: item.id) {
            enqueue(item: item, remote: nil, headers: item.requestHeaders ?? [:], resumeData: resumeData)
            return
        }
        guard let urlString = item.remoteUrl, let remote = URL(string: urlString) else {
            update(item.id) {
                $0.status = .failed
                $0.errorMessage = "Cannot resume — missing download URL"
            }
            return
        }
        enqueue(item: item, remote: remote, headers: item.requestHeaders ?? [:], resumeData: nil)
    }

    func cancel(_ item: DownloadItem) {
        cancellingIds.insert(item.id)
        delete(item)
    }

    func delete(_ item: DownloadItem) {
        progressObservers[item.id]?.invalidate()
        progressObservers[item.id] = nil
        if let task = tasks[item.id] {
            cancellingIds.insert(item.id)
            task.cancel()
            tasks[item.id] = nil
        }
        clearResumeData(for: item.id)
        for sub in item.subtitles {
            try? FileManager.default.removeItem(at: downloadsDirectory.appendingPathComponent(sub.fileName))
        }
        if let path = item.localPath {
            try? FileManager.default.removeItem(atPath: path)
        }
        try? FileManager.default.removeItem(at: downloadsDirectory.appendingPathComponent(item.fileName))
        items.removeAll { $0.id == item.id }
        save()
    }

    func deleteSeries(contentId: String) {
        for item in items.filter({ $0.contentId == contentId && $0.isSeriesEpisode }) {
            delete(item)
        }
    }

    func updatePlaybackProgress(id: String, progressSeconds: Int, durationSeconds: Int) {
        update(id) {
            $0.playbackProgressSeconds = max(0, progressSeconds)
            $0.playbackDurationSeconds = max(0, durationSeconds)
            $0.pendingProgressSync = true
        }
    }

    func localFileURL(for item: DownloadItem) -> URL? {
        if let path = item.localPath, FileManager.default.fileExists(atPath: path) {
            return URL(fileURLWithPath: path)
        }
        let dest = downloadsDirectory.appendingPathComponent(item.fileName)
        return FileManager.default.fileExists(atPath: dest.path) ? dest : nil
    }

    func localSubtitleURL(_ subtitle: OfflineSubtitle) -> URL? {
        let url = downloadsDirectory.appendingPathComponent(subtitle.fileName)
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }

    func captionTracks(for item: DownloadItem) -> [CaptionTrack] {
        item.subtitles.compactMap { sub in
            guard let url = localSubtitleURL(sub) else { return nil }
            return CaptionTrack(
                url: url.absoluteString,
                language: sub.language,
                languageName: sub.languageName.isEmpty ? sub.language : sub.languageName,
                provider: VideoSource.moviebox
            )
        }
    }

    // MARK: - Private

    private func filtered(_ query: String) -> [DownloadItem] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return items }
        return items.filter { $0.title.lowercased().contains(q) || $0.displayTitle.lowercased().contains(q) }
    }

    private func downloadCaptions(
        _ captions: [CaptionTrack],
        safeTitle: String,
        season: Int,
        episode: Int
    ) async -> [OfflineSubtitle] {
        var result: [OfflineSubtitle] = []
        for caption in captions {
            let urlString = caption.url.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !urlString.isEmpty,
                  !urlString.lowercased().contains(".m3u8"),
                  let remote = URL(string: urlString)
            else { continue }
            let ext = subtitleExtension(urlString)
            let lang = caption.language.isEmpty ? "und" : caption.language
            let fileName = buildSubtitleFileName(safeTitle, season: season, episode: episode, language: lang, ext: ext)
            let dest = downloadsDirectory.appendingPathComponent(fileName)
            if FileManager.default.fileExists(atPath: dest.path) {
                result.append(OfflineSubtitle(
                    fileName: fileName,
                    language: caption.language,
                    languageName: caption.languageName
                ))
                continue
            }
            var request = URLRequest(url: remote)
            request.setValue(AppConfig.iosUserAgent, forHTTPHeaderField: "User-Agent")
            do {
                let (data, response) = try await URLSession.shared.data(for: request)
                let code = (response as? HTTPURLResponse)?.statusCode ?? 0
                guard (200...299).contains(code), !data.isEmpty else { continue }
                try data.write(to: dest, options: .atomic)
                result.append(OfflineSubtitle(
                    fileName: fileName,
                    language: caption.language,
                    languageName: caption.languageName
                ))
            } catch {
                continue
            }
        }
        return result
    }

    private func enqueue(
        item: DownloadItem,
        remote: URL?,
        headers: [String: String],
        resumeData: Data?
    ) {
        progressObservers[item.id]?.invalidate()
        progressObservers[item.id] = nil
        tasks[item.id]?.cancel()
        tasks[item.id] = nil

        let task: URLSessionDownloadTask
        if let resumeData {
            task = URLSession.shared.downloadTask(withResumeData: resumeData) { [weak self] tempURL, _, error in
                Task { @MainActor in
                    self?.finish(itemId: item.id, fileName: item.fileName, tempURL: tempURL, error: error)
                }
            }
            clearResumeData(for: item.id)
        } else if let remote {
            var request = URLRequest(url: remote)
            headers.forEach { request.setValue($0.value, forHTTPHeaderField: $0.key) }
            task = URLSession.shared.downloadTask(with: request) { [weak self] tempURL, _, error in
                Task { @MainActor in
                    self?.finish(itemId: item.id, fileName: item.fileName, tempURL: tempURL, error: error)
                }
            }
        } else {
            update(item.id) {
                $0.status = .failed
                $0.errorMessage = "Cannot start download"
            }
            return
        }

        progressObservers[item.id] = task.progress.observe(\.fractionCompleted) { [weak self] progress, _ in
            Task { @MainActor in
                self?.update(item.id) {
                    guard $0.status == .running || $0.status == .pending else { return }
                    $0.status = .running
                    $0.progress = progress.fractionCompleted
                }
            }
        }
        tasks[item.id] = task
        update(item.id) {
            $0.status = .running
            $0.errorMessage = nil
        }
        task.resume()
    }

    private func finish(itemId: String, fileName: String, tempURL: URL?, error: Error?) {
        progressObservers[itemId]?.invalidate()
        progressObservers[itemId] = nil
        tasks[itemId] = nil

        if pausingIds.contains(itemId) || cancellingIds.contains(itemId) {
            pausingIds.remove(itemId)
            cancellingIds.remove(itemId)
            return
        }
        if let error {
            if (error as? URLError)?.code == .cancelled {
                if items.contains(where: { $0.id == itemId }) {
                    update(itemId) {
                        if $0.status != .success { $0.status = .paused }
                    }
                }
                return
            }
            update(itemId) {
                $0.status = .failed
                $0.errorMessage = error.localizedDescription
            }
            return
        }
        guard let tempURL else {
            update(itemId) {
                $0.status = .failed
                $0.errorMessage = "Download failed"
            }
            return
        }
        let dest = downloadsDirectory.appendingPathComponent(fileName)
        try? FileManager.default.removeItem(at: dest)
        do {
            try FileManager.default.moveItem(at: tempURL, to: dest)
            let fileBytes = (try? FileManager.default.attributesOfItem(atPath: dest.path)[.size] as? NSNumber)?.int64Value
            clearResumeData(for: itemId)
            update(itemId) {
                $0.status = .success
                $0.progress = 1
                $0.localPath = dest.path
                $0.errorMessage = nil
                if let fileBytes, fileBytes > 0 {
                    $0.totalBytes = fileBytes
                }
            }
        } catch {
            update(itemId) {
                $0.status = .failed
                $0.errorMessage = error.localizedDescription
            }
        }
    }

    private func resumeDataURL(for id: String) -> URL {
        downloadsDirectory.appendingPathComponent("\(id).resume")
    }

    private func writeResumeData(_ data: Data, for id: String) {
        try? data.write(to: resumeDataURL(for: id), options: .atomic)
    }

    private func readResumeData(for id: String) -> Data? {
        try? Data(contentsOf: resumeDataURL(for: id))
    }

    private func clearResumeData(for id: String) {
        try? FileManager.default.removeItem(at: resumeDataURL(for: id))
    }

    private func update(_ id: String, mutate: (inout DownloadItem) -> Void) {
        guard let index = items.firstIndex(where: { $0.id == id }) else { return }
        mutate(&items[index])
        save()
    }

    private func upsert(_ item: DownloadItem) {
        if let index = items.firstIndex(where: { $0.id == item.id }) {
            items[index] = item
        } else {
            items.insert(item, at: 0)
        }
        save()
    }

    private func save() {
        guard let data = try? JSONEncoder().encode(items) else { return }
        UserDefaults.standard.set(data, forKey: defaultsKey)
    }

    private func load() -> [DownloadItem] {
        guard let data = UserDefaults.standard.data(forKey: defaultsKey),
              let decoded = try? JSONDecoder().decode([DownloadItem].self, from: data)
        else { return [] }
        return decoded
    }

    private func safeTitle(_ title: String) -> String {
        let allowed = CharacterSet.alphanumerics.union(.whitespaces)
        return String(title.unicodeScalars.map { allowed.contains($0) ? Character($0) : "_" })
            .replacingOccurrences(of: " ", with: "_")
            .prefix(48)
            .description
    }

    private func buildFileName(_ title: String, season: Int, episode: Int, resolution: String) -> String {
        if season > 0 {
            return "\(title)_S\(season)E\(episode)_\(resolution).mp4"
        }
        return "\(title)_\(resolution).mp4"
    }

    private func buildSubtitleFileName(
        _ title: String,
        season: Int,
        episode: Int,
        language: String,
        ext: String
    ) -> String {
        let lang = language.replacingOccurrences(of: "/", with: "_")
        if season > 0 {
            return "\(title)_S\(season)E\(episode)_\(lang).\(ext)"
        }
        return "\(title)_\(lang).\(ext)"
    }

    private func subtitleExtension(_ url: String) -> String {
        let lower = url.lowercased()
        if lower.contains(".vtt") { return "vtt" }
        if lower.contains(".ass") { return "ass" }
        if lower.contains(".ssa") { return "ssa" }
        if lower.contains(".ttml") { return "ttml" }
        return "srt"
    }
}

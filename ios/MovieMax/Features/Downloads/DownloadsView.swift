import AVFoundation
import SwiftUI

struct DownloadsView: View {
    @EnvironmentObject private var appState: AppState
    @StateObject private var store = DownloadsStore.shared
    @State private var query = ""

    private var movies: [DownloadItem] { store.movieItems(matching: query) }
    private var series: [(contentId: String, title: String, posterUrl: String?, episodes: [DownloadItem])] {
        store.seriesGroups(matching: query)
    }

    var body: some View {
        Group {
            if store.items.isEmpty {
                emptyState
            } else {
                List {
                    Section {
                        TextField("Search downloads", text: $query)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .foregroundStyle(.white)
                    }
                    .listRowBackground(MovieMaxTheme.surface)

                    if movies.isEmpty && series.isEmpty {
                        Text("No results found")
                            .foregroundStyle(MovieMaxTheme.grayText)
                            .listRowBackground(MovieMaxTheme.surface)
                    }

                    if !series.isEmpty {
                        Section("Series") {
                            ForEach(series, id: \.contentId) { group in
                                NavigationLink {
                                    DownloadedSeriesView(
                                        contentId: group.contentId,
                                        title: group.title
                                    )
                                } label: {
                                    seriesRow(group)
                                }
                                .listRowBackground(MovieMaxTheme.surface)
                                .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                                    Button(role: .destructive) {
                                        store.deleteSeries(contentId: group.contentId)
                                    } label: {
                                        Label("Delete All", systemImage: "trash")
                                    }
                                }
                            }
                        }
                    }

                    if !movies.isEmpty {
                        Section("Movies") {
                            ForEach(movies) { item in
                                downloadRow(item)
                            }
                        }
                    }
                }
                .scrollContentBackground(.hidden)
            }
        }
        .background(MovieMaxTheme.background.ignoresSafeArea())
        .navigationTitle("Downloads")
    }

    private var emptyState: some View {
        VStack(spacing: 12) {
            Image(systemName: "arrow.down.circle")
                .font(.system(size: 48))
                .foregroundStyle(MovieMaxTheme.cyan)
            Text("No downloads yet")
                .foregroundStyle(.white)
            Text("Open a title and tap Download to save offline.")
                .font(.caption)
                .foregroundStyle(MovieMaxTheme.grayText)
                .multilineTextAlignment(.center)
        }
        .padding()
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func seriesRow(_ group: (contentId: String, title: String, posterUrl: String?, episodes: [DownloadItem])) -> some View {
        HStack(spacing: 12) {
            ZStack(alignment: .topTrailing) {
                if group.episodes.count > 1 {
                    RoundedRectangle(cornerRadius: 6)
                        .fill(MovieMaxTheme.surface)
                        .frame(width: 48, height: 72)
                        .offset(x: 4, y: -4)
                }
                RemotePoster(urlString: group.posterUrl, title: group.title)
                    .frame(width: 54, height: 80)
                    .clipped()
                    .clipShape(RoundedRectangle(cornerRadius: 6))
            }
            VStack(alignment: .leading, spacing: 4) {
                Text(group.title)
                    .foregroundStyle(.white)
                    .font(.headline)
                    .lineLimit(2)
                Text("\(group.episodes.count) Episodes")
                    .font(.caption)
                    .foregroundStyle(MovieMaxTheme.grayText)
            }
            Spacer()
        }
    }

    @ViewBuilder
    private func downloadRow(_ item: DownloadItem) -> some View {
        HStack(spacing: 12) {
            Button {
                if item.status == .success {
                    appState.path.append(.offlineWatch(item))
                }
            } label: {
                HStack(spacing: 12) {
                    RemotePoster(urlString: item.posterUrl, title: item.title)
                        .frame(width: 54, height: 80)
                        .clipped()
                        .clipShape(RoundedRectangle(cornerRadius: 6))
                    VStack(alignment: .leading, spacing: 6) {
                        Text(item.isSeriesEpisode ? item.episodeLabel : item.title)
                            .foregroundStyle(.white)
                            .lineLimit(2)
                        statusLabel(item)
                        if item.status == .running || item.status == .pending || item.status == .paused {
                            ProgressView(value: item.progress)
                                .tint(MovieMaxTheme.cyan)
                        }
                    }
                    Spacer(minLength: 0)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(item.status != .success)

            downloadActions(item)
        }
        .listRowBackground(MovieMaxTheme.surface)
        .swipeActions(edge: .trailing, allowsFullSwipe: true) {
            Button(role: .destructive) {
                store.cancel(item)
            } label: {
                Label("Delete", systemImage: "trash")
            }
        }
    }

    @ViewBuilder
    private func downloadActions(_ item: DownloadItem) -> some View {
        HStack(spacing: 4) {
            switch item.status {
            case .running, .pending:
                Button { store.pause(item) } label: {
                    Image(systemName: "pause.circle.fill")
                        .font(.title2)
                        .foregroundStyle(MovieMaxTheme.cyan)
                }
                .buttonStyle(.plain)
                Button { store.cancel(item) } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.title2)
                        .foregroundStyle(.red.opacity(0.9))
                }
                .buttonStyle(.plain)
            case .paused, .failed:
                Button { store.resume(item) } label: {
                    Image(systemName: "play.circle.fill")
                        .font(.title2)
                        .foregroundStyle(MovieMaxTheme.cyan)
                }
                .buttonStyle(.plain)
                Button { store.cancel(item) } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.title2)
                        .foregroundStyle(.red.opacity(0.9))
                }
                .buttonStyle(.plain)
            case .success:
                Button { store.delete(item) } label: {
                    Image(systemName: "trash.circle.fill")
                        .font(.title2)
                        .foregroundStyle(.red.opacity(0.85))
                }
                .buttonStyle(.plain)
            }
        }
    }

    @ViewBuilder
    private func statusLabel(_ item: DownloadItem) -> some View {
        let quality = item.resolution.map { "\($0.filter(\.isNumber))p" }
        let size = item.sizeLabel
        let meta = [quality, size].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
        let subCount = item.subtitles.count
        let withSubs = subCount > 0 ? (meta.isEmpty ? "\(subCount) subs" : "\(meta) · \(subCount) subs") : meta
        switch item.status {
        case .success:
            Text(withSubs.isEmpty ? "Ready" : "\(withSubs) · Ready")
                .font(.caption)
                .foregroundStyle(MovieMaxTheme.cyan)
        case .running, .pending:
            Text(meta.isEmpty ? "Downloading \(Int(item.progress * 100))%" : "\(meta) · \(Int(item.progress * 100))%")
                .font(.caption)
                .foregroundStyle(MovieMaxTheme.grayText)
        case .failed:
            Text(item.errorMessage ?? "Failed")
                .font(.caption)
                .foregroundStyle(.red)
        case .paused:
            Text(meta.isEmpty ? "Paused" : "\(meta) · Paused")
                .font(.caption)
                .foregroundStyle(MovieMaxTheme.grayText)
        }
    }
}

struct DownloadedSeriesView: View {
    let contentId: String
    let title: String
    @EnvironmentObject private var appState: AppState
    @StateObject private var store = DownloadsStore.shared
    @Environment(\.dismiss) private var dismiss

    private var episodes: [DownloadItem] { store.episodes(for: contentId) }

    var body: some View {
        List {
            ForEach(episodes) { item in
                HStack(spacing: 12) {
                    Button {
                        if item.status == .success {
                            appState.path.append(.offlineWatch(item))
                        }
                    } label: {
                        HStack(spacing: 12) {
                            RemotePoster(urlString: item.posterUrl, title: item.title)
                                .frame(width: 54, height: 80)
                                .clipped()
                                .clipShape(RoundedRectangle(cornerRadius: 6))
                            VStack(alignment: .leading, spacing: 6) {
                                Text(item.episodeLabel)
                                    .foregroundStyle(.white)
                                DownloadsViewStatus(item: item)
                                if item.status == .running || item.status == .pending || item.status == .paused {
                                    ProgressView(value: item.progress).tint(MovieMaxTheme.cyan)
                                }
                            }
                            Spacer(minLength: 0)
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .disabled(item.status != .success)

                    DownloadsViewActions(item: item, store: store)
                }
                .listRowBackground(MovieMaxTheme.surface)
                .swipeActions {
                    Button(role: .destructive) { store.cancel(item) } label: {
                        Label("Delete", systemImage: "trash")
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(MovieMaxTheme.background.ignoresSafeArea())
        .navigationTitle(title)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button("Delete All", role: .destructive) {
                    store.deleteSeries(contentId: contentId)
                    dismiss()
                }
                .foregroundStyle(.red)
            }
        }
        .onChange(of: episodes.count) { _, count in
            if count == 0 { dismiss() }
        }
    }
}

/// Shared status/actions so series screen can reuse without duplicating private methods.
private struct DownloadsViewStatus: View {
    let item: DownloadItem
    var body: some View {
        let quality = item.resolution.map { "\($0.filter(\.isNumber))p" }
        let size = item.sizeLabel
        let meta = [quality, size].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
        switch item.status {
        case .success:
            Text(meta.isEmpty ? "Ready" : "\(meta) · Ready")
                .font(.caption).foregroundStyle(MovieMaxTheme.cyan)
        case .running, .pending:
            Text(meta.isEmpty ? "Downloading \(Int(item.progress * 100))%" : "\(meta) · \(Int(item.progress * 100))%")
                .font(.caption).foregroundStyle(MovieMaxTheme.grayText)
        case .failed:
            Text(item.errorMessage ?? "Failed").font(.caption).foregroundStyle(.red)
        case .paused:
            Text(meta.isEmpty ? "Paused" : "\(meta) · Paused")
                .font(.caption).foregroundStyle(MovieMaxTheme.grayText)
        }
    }
}

private struct DownloadsViewActions: View {
    let item: DownloadItem
    let store: DownloadsStore
    var body: some View {
        HStack(spacing: 4) {
            switch item.status {
            case .running, .pending:
                Button { store.pause(item) } label: {
                    Image(systemName: "pause.circle.fill").font(.title2).foregroundStyle(MovieMaxTheme.cyan)
                }.buttonStyle(.plain)
                Button { store.cancel(item) } label: {
                    Image(systemName: "xmark.circle.fill").font(.title2).foregroundStyle(.red.opacity(0.9))
                }.buttonStyle(.plain)
            case .paused, .failed:
                Button { store.resume(item) } label: {
                    Image(systemName: "play.circle.fill").font(.title2).foregroundStyle(MovieMaxTheme.cyan)
                }.buttonStyle(.plain)
                Button { store.cancel(item) } label: {
                    Image(systemName: "xmark.circle.fill").font(.title2).foregroundStyle(.red.opacity(0.9))
                }.buttonStyle(.plain)
            case .success:
                Button { store.delete(item) } label: {
                    Image(systemName: "trash.circle.fill").font(.title2).foregroundStyle(.red.opacity(0.85))
                }.buttonStyle(.plain)
            }
        }
    }
}

struct OfflineWatchView: View {
    let item: DownloadItem
    @Environment(\.dismiss) private var dismiss
    @StateObject private var playerModel = NetflixPlayerModel()
    @State private var ready = false
    @State private var missing = false
    @State private var lastSyncedProgress = 0

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if missing {
                VStack(spacing: 12) {
                    Text("File not found").foregroundStyle(.white)
                    Button("Close") { close() }.foregroundStyle(MovieMaxTheme.cyan)
                }
            } else if ready {
                NetflixPlayerView(
                    model: playerModel,
                    title: item.displayTitle,
                    subtitle: item.resolution.map { "\($0.filter(\.isNumber))p · Offline" } ?? "Offline",
                    sources: [],
                    selected: nil,
                    onSelectSource: { _ in },
                    onClose: close
                )
            } else {
                ProgressView().tint(.white)
            }
        }
        .navigationBarBackButtonHidden(true)
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .statusBarHidden(true)
        .task {
            OrientationLock.lockLandscape()
            if let url = DownloadsStore.shared.localFileURL(for: item) {
                PlaybackAudio.activate()
                playerModel.replace(with: AVPlayerItem(url: url))
                let captions = DownloadsStore.shared.captionTracks(for: item)
                playerModel.configureCaptions(captions, autoSelectEnglish: true)
                ready = true
                await resumeIfNeeded()
            } else {
                missing = true
            }
        }
        .onChange(of: playerModel.position) { _, _ in
            Task { await syncProgress(force: false) }
        }
        .onDisappear {
            Task { await syncProgress(force: true) }
            playerModel.teardown()
            OrientationLock.unlockAll()
        }
    }

    private func close() {
        Task { await syncProgress(force: true) }
        playerModel.teardown()
        OrientationLock.unlockAll()
        dismiss()
    }

    private func resumeIfNeeded() async {
        let local = item.playbackProgressSeconds
        if local > 30 {
            try? await Task.sleep(nanoseconds: 300_000_000)
            playerModel.seek(to: Double(local), exact: true)
            return
        }
        if let history = await LibraryRepository().latestHistory(mediaId: item.contentId),
           let progress = history.progressSeconds,
           progress > 30,
           (history.season ?? 0) == item.season,
           (history.episode ?? 0) == item.episode {
            try? await Task.sleep(nanoseconds: 300_000_000)
            playerModel.seek(to: Double(progress), exact: true)
        }
    }

    private func syncProgress(force: Bool) async {
        let progress = Int(playerModel.position.rounded())
        let duration = Int(playerModel.duration.rounded())
        guard progress > 0 else { return }
        if !force && abs(progress - lastSyncedProgress) < 20 { return }
        lastSyncedProgress = progress

        DownloadsStore.shared.updatePlaybackProgress(
            id: item.id,
            progressSeconds: progress,
            durationSeconds: duration
        )

        let media = MediaItem(
            id: item.contentId,
            title: item.title,
            coverUrl: item.posterUrl,
            type: item.subjectType,
            detailPath: item.detailPath,
            progressSeconds: progress,
            durationSeconds: duration
        )
        _ = await LibraryRepository().upsertWatchHistory(
            item: media,
            season: item.season,
            episode: item.episode,
            progressSeconds: progress,
            durationSeconds: duration
        )
    }
}

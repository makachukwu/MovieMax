import SwiftUI

struct DownloadPickerView: View {
    let subjectId: String
    let detailPath: String
    let title: String
    let poster: String
    let mediaType: Int
    let season: Int
    let episode: Int
    var episodeCount: Int = 0
    let onDone: (String) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var sources: [VideoSource] = []
    @State private var captions: [CaptionTrack] = []
    @State private var loading = true
    @State private var batching = false
    @State private var error: String?

    private var canBatchSeason: Bool {
        season > 0 && episodeCount > 1
    }

    var body: some View {
        NavigationStack {
            Group {
                if loading {
                    ListRowShimmer(rows: 4)
                } else if let error {
                    Text(error).foregroundStyle(.red).padding()
                } else if sources.isEmpty {
                    Text("No offline-capable sources found.")
                        .foregroundStyle(MovieMaxTheme.grayText)
                        .padding()
                } else {
                    List {
                        if canBatchSeason {
                            Section {
                                Button {
                                    Task { await startSeason(preferred: sources.first?.resolution ?? "720") }
                                } label: {
                                    HStack {
                                        VStack(alignment: .leading, spacing: 4) {
                                            Text("Download entire Season \(season)")
                                                .foregroundStyle(MovieMaxTheme.cyan)
                                            Text("\(episodeCount) episodes · best available quality")
                                                .font(.caption)
                                                .foregroundStyle(MovieMaxTheme.grayText)
                                        }
                                        Spacer()
                                        if batching {
                                            ProgressView().tint(MovieMaxTheme.cyan)
                                        } else {
                                            Image(systemName: "square.and.arrow.down.on.square")
                                                .foregroundStyle(MovieMaxTheme.cyan)
                                        }
                                    }
                                }
                                .disabled(batching)
                                .listRowBackground(MovieMaxTheme.surface)
                            }
                        }

                        Section(season > 0 ? "This episode (E\(episode))" : "Quality") {
                            ForEach(sources) { source in
                                Button {
                                    Task { await start(source) }
                                } label: {
                                    HStack {
                                        VStack(alignment: .leading, spacing: 4) {
                                            Text(source.qualityLabel)
                                                .foregroundStyle(MovieMaxTheme.cyan)
                                            HStack(spacing: 6) {
                                                if let size = source.sizeLabel {
                                                    Text(size)
                                                        .font(.caption)
                                                        .foregroundStyle(MovieMaxTheme.grayText)
                                                }
                                                if !captions.isEmpty {
                                                    Text("· \(captions.count) subs")
                                                        .font(.caption)
                                                        .foregroundStyle(MovieMaxTheme.grayText)
                                                }
                                            }
                                        }
                                        Spacer()
                                        Image(systemName: "arrow.down.circle")
                                            .foregroundStyle(MovieMaxTheme.cyan)
                                    }
                                }
                                .disabled(batching)
                                .listRowBackground(MovieMaxTheme.surface)
                            }
                        }
                    }
                    .scrollContentBackground(.hidden)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(MovieMaxTheme.background.ignoresSafeArea())
            .navigationTitle("Download")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }
                        .disabled(batching)
                }
            }
            .task { await load() }
        }
    }

    private func load() async {
        loading = true
        do {
            let files = try await WatchRepository().getMediaFiles(
                subjectId: subjectId,
                detailPath: detailPath,
                season: season,
                episode: episode,
                tmdbId: StreamTmdbIds.parse(subjectId),
                tv: mediaType == 2 || season > 0,
                forDownload: true
            )
            sources = files?.offlineDownloadSources ?? []
            captions = (files?.captions ?? []).filter { caption in
                let url = caption.url.lowercased()
                return !url.contains(".m3u8") && !url.isEmpty
            }
            if sources.isEmpty {
                error = "No progressive MP4 sources available for offline download."
            }
        } catch {
            self.error = error.localizedDescription
        }
        loading = false
    }

    private func start(_ source: VideoSource) async {
        do {
            try await DownloadsStore.shared.start(
                contentId: subjectId,
                title: title,
                detailPath: detailPath,
                season: season,
                episode: episode,
                posterUrl: poster,
                subjectType: mediaType,
                source: source,
                captions: captions
            )
            onDone("Download started")
            dismiss()
        } catch {
            self.error = error.localizedDescription
        }
    }

    private func startSeason(preferred: String) async {
        batching = true
        let queued = await DownloadsStore.shared.startSeasonBatch(
            contentId: subjectId,
            title: title,
            detailPath: detailPath,
            posterUrl: poster,
            subjectType: mediaType,
            season: season,
            episodeCount: episodeCount,
            preferredResolution: preferred
        )
        batching = false
        onDone(queued > 0 ? "Queued \(queued) episodes" : "No new episodes to download")
        dismiss()
    }
}

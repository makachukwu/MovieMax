import AVFoundation
import SwiftUI

struct LiveView: View {
    @EnvironmentObject private var appState: AppState
    @State private var matches: [LiveMatch] = []
    @State private var loading = true
    @State private var error: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text("Live")
                    .font(.largeTitle.bold())
                    .foregroundStyle(.white)
                Spacer()
            }
            .padding(.horizontal, 20)
            .padding(.top, 12)
            .padding(.bottom, 8)

            Group {
                if loading && matches.isEmpty {
                    LiveListShimmer()
                } else if matches.isEmpty {
                    VStack(spacing: 12) {
                        Spacer(minLength: 40)
                        Image(systemName: "sportscourt")
                            .font(.system(size: 40))
                            .foregroundStyle(MovieMaxTheme.cyan)
                        Text(error ?? "No live matches right now")
                            .foregroundStyle(.white)
                            .multilineTextAlignment(.center)
                        Button("Retry") {
                            Task { await load() }
                        }
                        .foregroundStyle(MovieMaxTheme.cyan)
                        Spacer()
                    }
                    .padding()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    List {
                        ForEach(matches) { match in
                            Button {
                                appState.path.append(.livePlayer(match))
                            } label: {
                                HStack(spacing: 12) {
                                    AsyncImage(url: URL(string: match.logo)) { image in
                                        image.resizable().scaledToFill()
                                    } placeholder: {
                                        Rectangle().fill(MovieMaxTheme.surface)
                                    }
                                    .frame(width: 64, height: 40)
                                    .clipped()
                                    .clipShape(RoundedRectangle(cornerRadius: 6))
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(match.name)
                                            .foregroundStyle(.white)
                                            .multilineTextAlignment(.leading)
                                        Text(match.league.isEmpty ? match.time : "\(match.league) · \(match.time)")
                                            .font(.caption)
                                            .foregroundStyle(MovieMaxTheme.grayText)
                                    }
                                    Spacer(minLength: 0)
                                    Image(systemName: "play.circle.fill")
                                        .foregroundStyle(MovieMaxTheme.cyan)
                                }
                            }
                            .listRowBackground(MovieMaxTheme.surface)
                        }
                    }
                    .scrollContentBackground(.hidden)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        }
        .background(MovieMaxTheme.background.ignoresSafeArea())
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.hidden, for: .navigationBar)
        .task {
            if matches.isEmpty { await load() }
        }
        .refreshable {
            await load()
        }
    }

    private func load() async {
        loading = true
        error = nil
        let loaded = await LiveRepository().matches()
        matches = loaded
        if loaded.isEmpty {
            error = "Couldn’t load live sports. Pull to refresh."
        }
        loading = false
    }
}

struct LivePlayerView: View {
    let match: LiveMatch
    @Environment(\.dismiss) private var dismiss
    @StateObject private var playerModel = NetflixPlayerModel()
    @State private var ready = false
    @State private var error: String?

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if let error {
                VStack(spacing: 12) {
                    Text(error).foregroundStyle(.white)
                    Button("Close") { close() }.foregroundStyle(MovieMaxTheme.cyan)
                }
            } else if ready {
                NetflixPlayerView(
                    model: playerModel,
                    title: match.name,
                    subtitle: match.league.isEmpty ? "Live" : match.league,
                    sources: [],
                    selected: nil,
                    onSelectSource: { _ in },
                    onClose: close
                )
            } else {
                ProgressView().tint(.white)
            }

            #if !targetEnvironment(macCatalyst)
            if !ready || error != nil {
                VStack {
                    HStack {
                        Button(action: close) {
                            Image(systemName: "chevron.down")
                                .font(.title2.weight(.semibold))
                                .foregroundStyle(.white)
                                .frame(width: 44, height: 44)
                                .background(.white.opacity(0.12))
                                .clipShape(Circle())
                        }
                        Spacer()
                    }
                    .padding(.horizontal, 20)
                    .padding(.top, 12)
                    Spacer()
                }
            }
            #endif
        }
        .navigationBarBackButtonHidden(true)
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .statusBarHidden(true)
        .task {
            OrientationLock.lockLandscape()
            await start()
        }
        .onDisappear {
            playerModel.teardown()
            OrientationLock.unlockAll()
        }
    }

    private func close() {
        playerModel.teardown()
        OrientationLock.unlockAll()
        dismiss()
    }

    private func start() async {
        let playback = await LiveRepository().resolvePlayback(match)
        guard let url = URL(string: playback.url), !playback.url.isEmpty else {
            error = "Invalid stream URL"
            return
        }
        PlaybackAudio.activate()
        // Mount the player layer first, then start — live HLS often stalls if play()
        // runs before AVPlayerLayer is attached.
        // Do not use HeaderAwarePlayerItem here: custom-scheme resource loading breaks HLS.
        ready = true
        try? await Task.sleep(nanoseconds: 50_000_000)
        var options: [String: Any] = [:]
        if !playback.headers.isEmpty {
            options["AVURLAssetHTTPHeaderFieldsKey"] = playback.headers
        }
        let asset = AVURLAsset(url: url, options: options)
        playerModel.replace(with: AVPlayerItem(asset: asset), live: true)
        if let fallback = playback.fallbackURL, !fallback.isEmpty {
            playerModel.onItemFailed = { _ in
                Task { @MainActor in
                    guard let fallbackURL = URL(string: fallback) else { return }
                    playerModel.replace(with: AVPlayerItem(url: fallbackURL), live: true)
                }
            }
        }
    }
}

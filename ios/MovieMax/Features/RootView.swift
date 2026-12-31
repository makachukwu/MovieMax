import SwiftUI

struct RootView: View {
    @EnvironmentObject private var appState: AppState
    #if targetEnvironment(macCatalyst)
    @State private var isMacFullscreen = MacPlayerWindow.isFullscreen
    #endif

    private var isPlayerRoute: Bool {
        guard let last = appState.path.last else { return false }
        switch last {
        case .watch, .livePlayer, .offlineWatch, .trailer:
            return true
        default:
            return false
        }
    }

    var body: some View {
        NavigationStack(path: $appState.path) {
            MainTabView()
                .navigationDestination(for: AppState.Route.self) { route in
                    switch route {
                    case .detail(let subjectId, let detailPath, let title, let cover, let mediaType):
                        DetailView(subjectId: subjectId, detailPath: detailPath, title: title, cover: cover, mediaType: mediaType)
                    case .watch(let subjectId, let detailPath, let title, let season, let episode, let poster, let mediaType, let restart):
                        WatchView(
                            subjectId: subjectId,
                            detailPath: detailPath,
                            title: title,
                            season: season,
                            episode: episode,
                            poster: poster,
                            mediaType: mediaType,
                            restart: restart
                        )
                        // Force a fresh player StateObject per episode — in-place route
                        // updates otherwise reuse a torn-down AVPlayer (blank + stale duration).
                        .id("\(subjectId)-s\(season)-e\(episode)")
                    case .livePlayer(let match):
                        LivePlayerView(match: match)
                    case .offlineWatch(let item):
                        OfflineWatchView(item: item)
                    case .trailer(let title, let url):
                        TrailerPlayerView(title: title, urlString: url)
                    case .search(let query):
                        SearchResultsView(initialQuery: query)
                    case .category(let title, let channelId, let genre):
                        CategoryView(title: title, channelId: channelId, genre: genre)
                    case .myList:
                        MyListView()
                    case .ai:
                        AiView()
                    case .downloads:
                        DownloadsView()
                    case .staff(let staffId, let name, let avatar):
                        StaffFilmographyView(staffId: staffId, name: name, avatarUrl: avatar.isEmpty ? nil : avatar)
                    case .settings:
                        SettingsView()
                    }
                }
        }
        .tint(MovieMaxTheme.cyan)
        #if targetEnvironment(macCatalyst)
        // Keep a back control above every player state (loading, error, picker)
        // so leaving playback never depends on auto-hiding player controls.
        .overlay(alignment: .topLeading) {
            if isPlayerRoute {
                Button {
                    if !appState.path.isEmpty { appState.path.removeLast() }
                } label: {
                    Image(systemName: "chevron.left")
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(.white)
                        .frame(width: 40, height: 40)
                        .background(.black.opacity(0.45))
                        .overlay(Circle().stroke(.white.opacity(0.25), lineWidth: 0.5))
                        .clipShape(Circle())
                }
                .buttonStyle(.plain)
                .keyboardShortcut(.cancelAction)
                .help("Back")
                .accessibilityLabel("Back")
                .padding(.leading, isMacFullscreen ? 20 : 86)
                .padding(.top, isMacFullscreen ? 14 : 8)
                .transition(.opacity)
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: MacPlayerWindow.didEnterFullScreen)) { _ in
            isMacFullscreen = true
        }
        .onReceive(NotificationCenter.default.publisher(for: MacPlayerWindow.didExitFullScreen)) { _ in
            isMacFullscreen = false
        }
        #endif
        .overlay(alignment: .top) {
            if let toast = appState.toast {
                Text(toast)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.black)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .background(MovieMaxTheme.cyan)
                    .clipShape(Capsule())
                    .padding(.top, 56)
                    .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .animation(.easeInOut(duration: 0.25), value: appState.toast)
        .onAppear { syncMacPlayerChrome() }
        .onChange(of: appState.path) { _, _ in syncMacPlayerChrome() }
    }

    private func syncMacPlayerChrome() {
        #if targetEnvironment(macCatalyst)
        MacPlayerWindow.setPlayerChromeHidden(isPlayerRoute)
        #endif
    }
}

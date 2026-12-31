import SwiftUI

@MainActor
final class HomeViewModel: ObservableObject {
    @Published var sections: [MediaSection] = []
    @Published var continueWatching: [MediaItem] = []
    @Published var loading = true
    @Published var error: String?

    private var loadGeneration = 0

    func load() async {
        loadGeneration += 1
        let generation = loadGeneration
        let showShimmer = sections.isEmpty && continueWatching.isEmpty
        if showShimmer { loading = true }

        async let homepageTask: Result<[MediaSection], Error> = {
            do { return .success(try await ContentRepository().homepage()) }
            catch { return .failure(error) }
        }()
        async let continueTask = LibraryRepository().continueWatching()

        let homeResult = await homepageTask
        let continued = await continueTask
        guard generation == loadGeneration else { return }

        switch homeResult {
        case .success(let next):
            sections = next
            error = next.isEmpty && continued.isEmpty ? "No titles loaded" : nil
        case .failure(let err):
            if sections.isEmpty {
                error = err.localizedDescription
            }
        }
        continueWatching = continued
        loading = false
    }

    /// Cheap refresh after playback updates the on-device history.
    func refreshContinueWatching() async {
        let continued = await LibraryRepository().continueWatching()
        if continueWatching != continued {
            continueWatching = continued
        }
    }
}

struct HomeView: View {
    @EnvironmentObject private var appState: AppState
    @StateObject private var model = HomeViewModel()
    @State private var greetingName: String?

    var body: some View {
        ScrollView(.vertical, showsIndicators: false) {
            VStack(alignment: .leading, spacing: 24) {
                HStack(alignment: .center) {
                    Text(homeTitle)
                        .font(.largeTitle.bold())
                        .foregroundStyle(MovieMaxTheme.cyan)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                        .contentTransition(.opacity)
                        .animation(Motion.soft, value: homeTitle)
                    Spacer(minLength: 12)
                    Button {
                        appState.openExploreSearch()
                    } label: {
                        Image(systemName: "magnifyingglass")
                            .font(.title3.weight(.semibold))
                            .foregroundStyle(.white)
                            .frame(width: 40, height: 40)
                            .background(MovieMaxTheme.surface)
                            .clipShape(Circle())
                    }
                    .buttonStyle(.pressScale)
                    .accessibilityLabel("Search")
                }
                .padding(.horizontal)

                if model.loading {
                    HomeShimmer()
                } else if !TmdbBrowseClient.isConfigured {
                    tmdbSetupPrompt
                } else if let error = model.error, model.sections.isEmpty, model.continueWatching.isEmpty {
                    Text(error).foregroundStyle(.red).padding()
                } else {
                    row("Continue Watching", model.continueWatching, progress: true, sectionIndex: 0)
                    ForEach(Array(model.sections.enumerated()), id: \.element.id) { index, section in
                        row(section.title, section.items, progress: false, sectionIndex: index + 1)
                    }
                }
            }
            .padding(.bottom, 24)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(MovieMaxTheme.background.ignoresSafeArea())
        .task {
            async let home: Void = model.load()
            async let name: Void = loadGreetingName()
            _ = await (home, name)
        }
        .refreshable {
            async let home: Void = model.load()
            async let name: Void = loadGreetingName()
            _ = await (home, name)
        }
        .onReceive(NotificationCenter.default.publisher(for: .movieMaxLibraryDidChange)) { _ in
            Task { await model.refreshContinueWatching() }
        }
        .onReceive(NotificationCenter.default.publisher(for: .movieMaxProfileDidChange)) { _ in
            Task { await loadGreetingName() }
        }
        .onReceive(NotificationCenter.default.publisher(for: .movieMaxTmdbKeyDidChange)) { _ in
            Task { await model.load() }
        }
    }

    private var tmdbSetupPrompt: some View {
        VStack(spacing: 12) {
            Image(systemName: "key.fill")
                .font(.system(size: 30, weight: .semibold))
                .foregroundStyle(MovieMaxTheme.cyan)
            Text("Add a TMDB API key")
                .font(.title3.bold())
                .foregroundStyle(.white)
            Text("Get a free key at themoviedb.org/settings/api, then paste it in Settings to load movies and shows.")
                .font(.subheadline)
                .foregroundStyle(MovieMaxTheme.grayText)
                .multilineTextAlignment(.center)
            Button {
                appState.path.append(.settings)
            } label: {
                Text("Open Settings")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.black)
                    .padding(.horizontal, 18)
                    .padding(.vertical, 10)
                    .background(MovieMaxTheme.cyan)
                    .clipShape(Capsule())
            }
            .buttonStyle(.plain)
            .padding(.top, 4)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 28)
        .padding(.top, 36)
    }

    private var homeTitle: String {
        if let name = greetingName?.trimmingCharacters(in: .whitespacesAndNewlines), !name.isEmpty {
            return "For \(name)"
        }
        return "For you"
    }

    private func loadGreetingName() async {
        let profile = await ProfileRepository().getProfile()
        if let username = profile.username?.trimmingCharacters(in: .whitespacesAndNewlines),
           !username.isEmpty {
            greetingName = username
        } else {
            greetingName = nil
        }
    }

    @ViewBuilder
    private func row(_ title: String, _ items: [MediaItem], progress: Bool, sectionIndex: Int) -> some View {
        if !items.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Text(title).font(.headline).foregroundStyle(.white).padding(.horizontal)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ForEach(Array(items.prefix(16).enumerated()), id: \.element.id) { index, item in
                            posterButton(item: item, progress: progress)
                                .entranceFade(delay: Motion.staggerDelay(index: index, step: 0.03, cap: 8))
                        }
                        if items.count > 16 {
                            ForEach(items.dropFirst(16)) { item in
                                posterButton(item: item, progress: progress)
                            }
                        }
                    }
                    .padding(.horizontal)
                }
            }
            .entranceFade(delay: Motion.staggerDelay(index: sectionIndex, step: 0.05, cap: 8))
        }
    }

    private func posterButton(item: MediaItem, progress: Bool) -> some View {
        Button {
            if progress, (item.progressSeconds ?? 0) > 0 {
                appState.openWatch(
                    subjectId: item.id,
                    detailPath: item.detailPath ?? "",
                    title: item.title,
                    season: item.season ?? 0,
                    episode: item.episode ?? 0,
                    poster: item.coverUrl ?? "",
                    mediaType: item.type
                )
            } else {
                appState.openDetail(item)
            }
        } label: {
            if progress {
                ProgressPosterCard(item: item)
            } else {
                PosterCard(item: item)
            }
        }
        .buttonStyle(.pressScale)
    }
}

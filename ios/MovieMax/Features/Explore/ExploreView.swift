import SwiftUI

enum ExploreFilters {
    static let genres = [
        "Action", "Adventure", "Animation", "Anime", "Comedy", "Crime", "Documentary",
        "Drama", "Family", "Fantasy", "Horror", "Mystery", "Period Drama",
        "Romance", "Sci-Fi", "Thriller", "Time Travel", "War", "Western",
    ]
    static let years: [String] = (1995...2026).reversed().map(String.init)
    static let countries = [
        "United States", "United Kingdom", "Korea", "Japan", "China", "India",
        "Nigeria", "France", "Germany", "Spain", "Italy", "Canada", "Australia",
        "Mexico", "Brazil", "Turkey", "Thailand", "Other",
    ]
}

struct ExploreView: View {
    @EnvironmentObject private var appState: AppState
    @State private var query = ""
    @State private var results: [MediaItem] = []
    @State private var suggestions: [String] = []
    @State private var popular: [String] = []
    @State private var trending: [MediaItem] = []
    @State private var loading = false
    @State private var hasSubmitted = false
    @State private var error: String?
    @State private var searchTask: Task<Void, Never>?
    @FocusState private var searchFocused: Bool

    var body: some View {
        VStack(spacing: 0) {
            searchBar
            if loading && results.isEmpty && hasSubmitted {
                PosterGridShimmer()
                Spacer(minLength: 0)
            } else if hasSubmitted {
                resultsGrid
            } else {
                idleContent
            }
        }
        .background(MovieMaxTheme.background.ignoresSafeArea())
        .task { await loadIdle() }
        .onAppear { consumeSearchFocusIfNeeded() }
        .onChange(of: appState.focusExploreSearch) { _, wantFocus in
            if wantFocus { consumeSearchFocusIfNeeded() }
        }
        .onChange(of: appState.selectedTab) { _, tab in
            if tab == 1 { consumeSearchFocusIfNeeded() }
        }
    }

    private func consumeSearchFocusIfNeeded() {
        guard appState.focusExploreSearch else { return }
        appState.focusExploreSearch = false
        // Wait a beat so the Explore tab is on-screen before focusing.
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 180_000_000)
            searchFocused = true
        }
    }

    private var searchBar: some View {
        HStack(spacing: 10) {
            Image(systemName: "magnifyingglass")
                .foregroundStyle(MovieMaxTheme.grayText)
            TextField("Search movies and shows", text: $query)
                .foregroundStyle(.white)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .focused($searchFocused)
                .onSubmit { Task { await submitSearch() } }
                .onChange(of: query) { _, value in
                    hasSubmitted = false
                    searchTask?.cancel()
                    searchTask = Task {
                        try? await Task.sleep(nanoseconds: 300_000_000)
                        guard !Task.isCancelled else { return }
                        if value.trimmingCharacters(in: .whitespacesAndNewlines).count >= 2 {
                            suggestions = (try? await ContentRepository().suggestTerms(keyword: value)) ?? []
                        } else {
                            suggestions = []
                        }
                    }
                }
            if !query.isEmpty {
                Button {
                    query = ""
                    hasSubmitted = false
                    results = []
                    suggestions = []
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(MovieMaxTheme.grayText)
                }
            }
        }
        .padding(12)
        .background(MovieMaxTheme.surface)
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .padding(.horizontal)
        .padding(.top, 8)
        .padding(.bottom, 4)
    }

    private var idleContent: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                Text("Explore")
                    .font(.largeTitle.bold())
                    .foregroundStyle(.white)
                    .padding(.horizontal)

                browseCards

                Text("Categories")
                    .font(.headline)
                    .foregroundStyle(.white)
                    .padding(.horizontal)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(ExploreFilters.genres, id: \.self) { genre in
                            Button {
                                let channelId = genre == "Anime" ? 2 : 1
                                appState.path.append(.category(title: genre, channelId: channelId, genre: genre))
                            } label: {
                                Text(genre)
                                    .font(.subheadline.weight(.medium))
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 8)
                                    .background(MovieMaxTheme.surface)
                                    .foregroundStyle(MovieMaxTheme.cyan)
                                    .clipShape(Capsule())
                            }
                        }
                    }
                    .padding(.horizontal)
                }

                if !query.isEmpty {
                    sectionLabel("Suggestions")
                    ForEach(suggestions, id: \.self) { term in
                        Button {
                            query = term
                            Task { await submitSearch() }
                        } label: {
                            Label(term, systemImage: "magnifyingglass")
                                .foregroundStyle(.white)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.horizontal)
                                .padding(.vertical, 8)
                        }
                    }
                    if suggestions.isEmpty {
                        Text("No suggestions")
                            .foregroundStyle(MovieMaxTheme.grayText)
                            .padding(.horizontal)
                    }
                } else {
                    if !popular.isEmpty {
                        sectionLabel("Popular searches")
                        ForEach(popular.prefix(12), id: \.self) { term in
                            Button {
                                query = term
                                Task { await submitSearch() }
                            } label: {
                                Label(term, systemImage: "chart.line.uptrend.xyaxis")
                                    .foregroundStyle(.white)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(.horizontal)
                                    .padding(.vertical, 8)
                            }
                        }
                    }

                    if !trending.isEmpty {
                        sectionLabel("Trending now")
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 10)], spacing: 12) {
                            ForEach(trending) { item in
                                Button { appState.openDetail(item) } label: {
                                    PosterCard(item: item, width: 110)
                                }
                            }
                        }
                        .padding(.horizontal)
                    }
                }

                if let error {
                    Text(error).foregroundStyle(.red).padding(.horizontal)
                }
            }
            .padding(.bottom, 24)
        }
    }

    private var browseCards: some View {
        HStack(spacing: 12) {
            Button {
                appState.path.append(.category(title: "Movies", channelId: 1, genre: nil))
            } label: {
                browseCard(title: "Movies", systemImage: "film", colors: [Color(red: 0.48, green: 0.12, blue: 0.64), Color(red: 0.29, green: 0.08, blue: 0.55)])
            }
            Button {
                appState.path.append(.category(title: "TV Series", channelId: 2, genre: nil))
            } label: {
                browseCard(title: "TV Series", systemImage: "tv", colors: [Color(red: 0.90, green: 0.32, blue: 0.0), Color(red: 0.75, green: 0.21, blue: 0.05)])
            }
        }
        .padding(.horizontal)
    }

    private func browseCard(title: String, systemImage: String, colors: [Color]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Image(systemName: systemImage)
                .font(.title2)
            Text(title)
                .font(.headline)
        }
        .foregroundStyle(.white)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .background(
            LinearGradient(colors: colors, startPoint: .topLeading, endPoint: .bottomTrailing)
        )
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }

    private var resultsGrid: some View {
        Group {
            if results.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .font(.largeTitle)
                        .foregroundStyle(MovieMaxTheme.grayText)
                    Text("No results for \"\(query)\"")
                        .foregroundStyle(.white)
                    Text("Try different keywords")
                        .font(.caption)
                        .foregroundStyle(MovieMaxTheme.grayText)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 10)], spacing: 12) {
                        ForEach(results) { item in
                            Button { appState.openDetail(item) } label: {
                                PosterCard(item: item, width: 110)
                            }
                        }
                    }
                    .padding()
                }
            }
        }
    }

    private func sectionLabel(_ title: String) -> some View {
        Text(title.uppercased())
            .font(.caption.weight(.bold))
            .foregroundStyle(MovieMaxTheme.grayText)
            .tracking(1)
            .padding(.horizontal)
    }

    private func loadIdle() async {
        async let hot = ContentRepository().hot()
        async let terms = ContentRepository().popularTerms()
        do {
            let lists = try await hot
            trending = Array((lists.movies + lists.shows).prefix(24))
        } catch {
            self.error = error.localizedDescription
        }
        popular = (try? await terms) ?? []
    }

    private func submitSearch() async {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        hasSubmitted = true
        loading = true
        error = nil
        do {
            results = try await ContentRepository().search(query: trimmed)
        } catch {
            self.error = error.localizedDescription
            results = []
        }
        loading = false
    }
}

struct SearchResultsView: View {
    let initialQuery: String
    @EnvironmentObject private var appState: AppState
    @State private var query: String
    @State private var results: [MediaItem] = []
    @State private var loading = false

    init(initialQuery: String) {
        self.initialQuery = initialQuery
        _query = State(initialValue: initialQuery)
    }

    var body: some View {
        VStack(spacing: 0) {
            TextField("Search movies and shows", text: $query)
                .padding()
                .background(MovieMaxTheme.surface)
                .foregroundStyle(.white)
                .padding()
                .onSubmit { Task { await search() } }
            if loading && results.isEmpty {
                PosterGridShimmer()
            } else {
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 10)], spacing: 12) {
                        ForEach(results) { item in
                            Button { appState.openDetail(item) } label: {
                                PosterCard(item: item, width: 110)
                            }
                        }
                    }
                    .padding()
                }
            }
        }
        .background(MovieMaxTheme.background.ignoresSafeArea())
        .navigationTitle("Search")
        .task {
            if !initialQuery.isEmpty {
                await search()
            }
        }
    }

    private func search() async {
        loading = true
        results = (try? await ContentRepository().search(query: query)) ?? []
        loading = false
    }
}

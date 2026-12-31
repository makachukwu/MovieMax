import SwiftUI

struct CategoryView: View {
    let title: String
    let channelId: Int
    let initialGenre: String?

    @EnvironmentObject private var appState: AppState
    @State private var items: [MediaItem] = []
    @State private var loading = true
    @State private var loadingMore = false
    @State private var hasMore = true
    @State private var page = 1
    @State private var selectedGenre: String?
    @State private var selectedYear: String?
    @State private var selectedCountry: String?
    @State private var error: String?

    init(title: String, channelId: Int, genre: String? = nil) {
        self.title = title
        self.channelId = channelId
        self.initialGenre = genre
        _selectedGenre = State(initialValue: genre)
    }

    var body: some View {
        VStack(spacing: 0) {
            filterBar
            if loading && items.isEmpty {
                PosterGridShimmer()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if let error, items.isEmpty {
                Text(error).foregroundStyle(.red).padding()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if items.isEmpty {
                Text("No titles match these filters.")
                    .foregroundStyle(MovieMaxTheme.grayText)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 10)], spacing: 12) {
                        ForEach(items) { item in
                            Button { appState.openDetail(item) } label: {
                                PosterCard(item: item, width: 110)
                            }
                        }
                        if hasMore {
                            Color.clear
                                .frame(height: 1)
                                .onAppear {
                                    Task { await loadMore() }
                                }
                        }
                    }
                    .padding()
                }
            }
        }
        .background(MovieMaxTheme.background.ignoresSafeArea())
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .task { await reload() }
    }

    private var filterBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                filterMenu(title: selectedGenre ?? "Genre", options: ["All"] + ExploreFilters.genres, selection: selectedGenre) { value in
                    selectedGenre = value == "All" ? nil : value
                    Task { await reload() }
                }
                filterMenu(title: selectedYear ?? "Year", options: ["All"] + ExploreFilters.years, selection: selectedYear) { value in
                    selectedYear = value == "All" ? nil : value
                    Task { await reload() }
                }
                filterMenu(title: selectedCountry ?? "Country", options: ["All"] + ExploreFilters.countries, selection: selectedCountry) { value in
                    selectedCountry = value == "All" ? nil : value
                    Task { await reload() }
                }
            }
            .padding(.horizontal)
            .padding(.vertical, 10)
        }
        .background(MovieMaxTheme.surface.opacity(0.55))
    }

    private func filterMenu(
        title: String,
        options: [String],
        selection: String?,
        onSelect: @escaping (String) -> Void
    ) -> some View {
        Menu {
            ForEach(options, id: \.self) { option in
                Button {
                    onSelect(option)
                } label: {
                    if option == (selection ?? "All") {
                        Label(option, systemImage: "checkmark")
                    } else {
                        Text(option)
                    }
                }
            }
        } label: {
            HStack(spacing: 6) {
                Text(title)
                Image(systemName: "chevron.down")
                    .font(.caption2)
            }
            .font(.subheadline.weight(.medium))
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(selection == nil ? MovieMaxTheme.background : MovieMaxTheme.cyan.opacity(0.2))
            .foregroundStyle(selection == nil ? .white : MovieMaxTheme.cyan)
            .clipShape(Capsule())
        }
    }

    private func reload() async {
        loading = true
        page = 1
        hasMore = true
        error = nil
        do {
            let result = try await ContentRepository().filter(
                page: 1,
                channelId: channelId,
                country: selectedCountry,
                genre: selectedGenre,
                year: selectedYear
            )
            items = result.items
            hasMore = result.hasMore
        } catch {
            self.error = error.localizedDescription
            items = []
            hasMore = false
        }
        loading = false
    }

    private func loadMore() async {
        guard hasMore, !loading, !loadingMore else { return }
        loadingMore = true
        let next = page + 1
        do {
            let result = try await ContentRepository().filter(
                page: next,
                channelId: channelId,
                country: selectedCountry,
                genre: selectedGenre,
                year: selectedYear
            )
            let existing = Set(items.map(\.id))
            items.append(contentsOf: result.items.filter { !existing.contains($0.id) })
            page = next
            hasMore = result.hasMore
        } catch {
            hasMore = false
        }
        loadingMore = false
    }
}

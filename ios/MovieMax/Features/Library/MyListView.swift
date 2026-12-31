import SwiftUI

struct MyListView: View {
    @EnvironmentObject private var appState: AppState
    @State private var items: [MediaItem] = []
    @State private var history: [MediaItem] = []
    @State private var loading = true
    @State private var historyFilter: HistoryFilter = .all

    private enum HistoryFilter: String, CaseIterable {
        case all = "All"
        case movies = "Movies"
        case series = "Series"
    }

    private var filteredHistory: [MediaItem] {
        switch historyFilter {
        case .all: return history
        case .movies: return history.filter { $0.type != 2 }
        case .series: return history.filter { $0.type == 2 }
        }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                section("My List", items)
                if !history.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("Watch History").font(.headline).foregroundStyle(.white).padding(.horizontal)
                        Picker("Filter", selection: $historyFilter) {
                            ForEach(HistoryFilter.allCases, id: \.self) { filter in
                                Text(filter.rawValue).tag(filter)
                            }
                        }
                        .pickerStyle(.segmented)
                        .padding(.horizontal)
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 10)], spacing: 12) {
                            ForEach(filteredHistory) { item in
                                Button { appState.openDetail(item) } label: {
                                    ProgressPosterCard(item: item, width: 110)
                                }
                            }
                        }
                        .padding(.horizontal)
                    }
                }
                if loading && items.isEmpty && history.isEmpty {
                    PosterGridShimmer(columns: 3, count: 9)
                } else if !loading, items.isEmpty, history.isEmpty {
                    Text("Titles you save or watch will show up here.")
                        .foregroundStyle(MovieMaxTheme.grayText)
                        .padding(.horizontal)
                }
            }
            .padding(.vertical)
        }
        .background(MovieMaxTheme.background.ignoresSafeArea())
        .navigationTitle("My List")
        .task { await load() }
        .refreshable { await load() }
        .onReceive(NotificationCenter.default.publisher(for: .movieMaxLibraryDidChange)) { _ in
            Task { await load() }
        }
    }

    @ViewBuilder
    private func section(_ title: String, _ items: [MediaItem]) -> some View {
        if !items.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Text(title).font(.headline).foregroundStyle(.white).padding(.horizontal)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 10)], spacing: 12) {
                    ForEach(items) { item in
                        Button { appState.openDetail(item) } label: {
                            ProgressPosterCard(item: item, width: 110)
                        }
                    }
                }
                .padding(.horizontal)
            }
        }
    }

    private func load() async {
        loading = true
        let library = LibraryRepository()
        async let list = library.myList()
        async let hist = library.watchHistory()
        items = await list
        history = await hist
        loading = false
    }
}

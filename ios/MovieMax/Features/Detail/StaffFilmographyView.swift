import SwiftUI

struct StaffFilmographyView: View {
    let staffId: String
    let name: String
    let avatarUrl: String?

    @EnvironmentObject private var appState: AppState
    @State private var items: [MediaItem] = []
    @State private var page = 1
    @State private var hasMore = false
    @State private var loading = true
    @State private var loadingMore = false
    @State private var error: String?

    private let columns = [
        GridItem(.flexible(), spacing: 12),
        GridItem(.flexible(), spacing: 12),
        GridItem(.flexible(), spacing: 12),
    ]

    var body: some View {
        Group {
            if loading && items.isEmpty {
                PosterGridShimmer()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if let error, items.isEmpty {
                VStack(spacing: 12) {
                    Text(error).foregroundStyle(.white).multilineTextAlignment(.center)
                    Button("Retry") { Task { await load(reset: true) } }
                        .foregroundStyle(MovieMaxTheme.cyan)
                }
                .padding()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    VStack(spacing: 16) {
                        header
                        if items.isEmpty {
                            Text("No titles found for this cast member.")
                                .foregroundStyle(MovieMaxTheme.grayText)
                                .padding(.top, 40)
                        } else {
                            LazyVGrid(columns: columns, spacing: 12) {
                                ForEach(items) { item in
                                    Button {
                                        appState.openDetail(item)
                                    } label: {
                                        VStack(alignment: .leading, spacing: 6) {
                                            AsyncImage(url: URL(string: item.coverUrl ?? "")) { image in
                                                image.resizable().scaledToFill()
                                            } placeholder: {
                                                Rectangle().fill(MovieMaxTheme.surface)
                                            }
                                            .frame(maxWidth: .infinity)
                                            .aspectRatio(2 / 3, contentMode: .fit)
                                            .clipped()
                                            .clipShape(RoundedRectangle(cornerRadius: 8))
                                            Text(item.title)
                                                .font(.caption2)
                                                .foregroundStyle(.white)
                                                .lineLimit(2)
                                                .multilineTextAlignment(.leading)
                                        }
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .padding(.horizontal)
                            if hasMore {
                                ShimmerBlock(cornerRadius: 6)
                                    .frame(width: 120, height: 14)
                                    .padding()
                                    .task { await loadMore() }
                            }
                        }
                    }
                    .padding(.bottom, 24)
                }
            }
        }
        .background(MovieMaxTheme.background.ignoresSafeArea())
        .navigationTitle(name)
        .navigationBarTitleDisplayMode(.inline)
        .task { await load(reset: true) }
    }

    private var header: some View {
        VStack(spacing: 10) {
            if let avatarUrl, let url = URL(string: avatarUrl), !avatarUrl.isEmpty {
                AsyncImage(url: url) { image in
                    image.resizable().scaledToFill()
                } placeholder: {
                    Circle().fill(MovieMaxTheme.surface)
                }
                .frame(width: 72, height: 72)
                .clipShape(Circle())
            } else {
                ZStack {
                    Circle().fill(MovieMaxTheme.surface)
                    Text(String(name.prefix(1)).uppercased())
                        .font(.title.bold())
                        .foregroundStyle(.white)
                }
                .frame(width: 72, height: 72)
            }
            Text(name).font(.headline).foregroundStyle(.white)
            Text("Filmography")
                .font(.caption)
                .foregroundStyle(MovieMaxTheme.grayText)
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 8)
    }

    private func load(reset: Bool) async {
        if reset {
            page = 1
            loading = true
            error = nil
        }
        let response = await StaffRepository().filmography(staffId: staffId, page: page)
        if reset {
            items = response.items
        } else {
            let existing = Set(items.map(\.id))
            items.append(contentsOf: response.items.filter { !existing.contains($0.id) })
        }
        hasMore = response.hasMore
        if items.isEmpty {
            error = "Couldn’t load filmography."
        }
        loading = false
        loadingMore = false
    }

    private func loadMore() async {
        guard hasMore, !loadingMore else { return }
        loadingMore = true
        page += 1
        await load(reset: false)
    }
}

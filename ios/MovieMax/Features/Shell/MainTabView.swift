import SwiftUI

struct MainTabView: View {
    @EnvironmentObject private var appState: AppState

    var body: some View {
        TabView(selection: $appState.selectedTab) {
            HomeView()
                .tabItem { Label("Home", systemImage: "house.fill") }
                .tag(0)
            ExploreView()
                .tabItem { Label("Explore", systemImage: "safari.fill") }
                .tag(1)
            LiveView()
                .tabItem { Label("Live", systemImage: "sportscourt.fill") }
                .tag(2)
            MyListView()
                .tabItem { Label("My List", systemImage: "heart.fill") }
                .tag(3)
            ProfileView()
                .tabItem { Label("Profile", systemImage: "person.fill") }
                .tag(4)
        }
        .tint(MovieMaxTheme.cyan)
        .toolbarBackground(MovieMaxTheme.surface, for: .tabBar)
    }
}

struct PosterCard: View {
    let item: MediaItem
    var width: CGFloat = 120

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            RemotePoster(urlString: item.coverUrl, title: item.title)
                .frame(width: width, height: width * 1.5)
                .clipped()
                .clipShape(RoundedRectangle(cornerRadius: 8))
            Text(item.title)
                .font(.caption)
                .foregroundStyle(.white)
                .lineLimit(2)
                .frame(width: width, alignment: .leading)
        }
    }
}

struct ProgressPosterCard: View {
    let item: MediaItem
    var width: CGFloat = 120

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ZStack(alignment: .bottom) {
                RemotePoster(urlString: item.coverUrl, title: item.title)
                    .frame(width: width, height: width * 1.5)
                    .clipped()
                if let fraction = item.progressFraction {
                    GeometryReader { geo in
                        ZStack(alignment: .leading) {
                            Rectangle().fill(Color.white.opacity(0.25))
                            Rectangle()
                                .fill(MovieMaxTheme.cyan)
                                .frame(width: geo.size.width * fraction)
                        }
                    }
                    .frame(height: 3)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 8))
            Text(item.title)
                .font(.caption)
                .foregroundStyle(.white)
                .lineLimit(2)
                .frame(width: width, alignment: .leading)
            if let season = item.season, season > 0, let episode = item.episode {
                Text("S\(season)E\(episode)")
                    .font(.caption2)
                    .foregroundStyle(MovieMaxTheme.grayText)
            }
        }
    }
}

import SwiftUI

struct DetailView: View {
    let subjectId: String
    let detailPath: String
    let title: String
    let cover: String
    let mediaType: Int

    @EnvironmentObject private var appState: AppState
    @State private var detail: DetailResponse?
    @State private var selectedSeason = 1
    @State private var selectedEpisode = 1
    @State private var error: String?
    @State private var showDownloadPicker = false
    @State private var toast: String?
    @State private var inMyList = false
    @State private var history: MediaItem?
    @State private var moreLikeThis: [MediaItem] = []

    private var isShow: Bool {
        (detail?.subject?.subjectType ?? mediaType) == 2
    }

    private var playLabel: String {
        guard let history else { return "Play" }
        if !isShow { return "Continue" }
        let s = history.season ?? selectedSeason
        let e = history.episode ?? selectedEpisode
        return String(format: "Continue S%02d E%d", s, e)
    }

    private var showRestart: Bool {
        (history?.progressSeconds ?? 0) > 60
    }

    var body: some View {
        GeometryReader { page in
            ScrollView(.vertical, showsIndicators: false) {
                VStack(alignment: .leading, spacing: 0) {
                    detailHero(width: page.size.width)

                    VStack(alignment: .leading, spacing: 12) {
                        if !hasLogo {
                            Text(detail?.subject?.title ?? title)
                                .font(.title.bold())
                                .foregroundStyle(.white)
                                .fixedSize(horizontal: false, vertical: true)
                        }

                        metaRow

                        if let genres = detail?.subject?.genres, !genres.isEmpty {
                            Text(genres.joined(separator: " · "))
                                .font(.caption)
                                .foregroundStyle(MovieMaxTheme.grayText)
                                .fixedSize(horizontal: false, vertical: true)
                        }

                        if let overview = detail?.subject?.description, !overview.isEmpty {
                            Text(overview)
                                .font(.subheadline)
                                .foregroundStyle(MovieMaxTheme.grayText)
                                .multilineTextAlignment(.leading)
                                .fixedSize(horizontal: false, vertical: true)
                        }

                        actionButtons

                        if let toast {
                            Text(toast).font(.caption).foregroundStyle(MovieMaxTheme.cyan)
                        }

                        if isShow, let seasons = detail?.seasons, !seasons.isEmpty {
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 8) {
                                    ForEach(seasons, id: \.season) { season in
                                        Button {
                                            selectedSeason = season.season
                                        } label: {
                                            Text("Season \(season.season)")
                                                .font(.subheadline.weight(.semibold))
                                                .foregroundStyle(selectedSeason == season.season ? .black : .white)
                                                .padding(.horizontal, 14)
                                                .padding(.vertical, 8)
                                                .background(
                                                    selectedSeason == season.season
                                                        ? MovieMaxTheme.cyan
                                                        : MovieMaxTheme.surface
                                                )
                                                .clipShape(Capsule())
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            }
                            episodeGrid(seasons)
                        }

                        if let cast = detail?.cast, !cast.isEmpty {
                            Text("Cast").font(.headline).foregroundStyle(.white)
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(alignment: .top, spacing: 10) {
                                    ForEach(Array(cast.enumerated()), id: \.element.id) { _, member in
                                        Button {
                                            appState.openStaff(member)
                                        } label: {
                                            VStack(spacing: 6) {
                                                AsyncImage(url: URL(string: member.avatarUrl ?? "")) { image in
                                                    image.resizable().scaledToFill()
                                                } placeholder: {
                                                    Circle().fill(MovieMaxTheme.surface)
                                                }
                                                .frame(width: 64, height: 64)
                                                .clipShape(Circle())
                                                Text(member.name)
                                                    .font(.caption2)
                                                    .foregroundStyle(.white)
                                                    .lineLimit(2)
                                                    .multilineTextAlignment(.center)
                                                if !member.character.isEmpty {
                                                    Text(member.character)
                                                        .font(.caption2)
                                                        .foregroundStyle(MovieMaxTheme.grayText)
                                                        .lineLimit(1)
                                                }
                                            }
                                            .frame(width: 76)
                                        }
                                        .buttonStyle(.plain)
                                        .disabled(!canOpenStaff(member))
                                    }
                                }
                            }
                        }

                        if !moreLikeThis.isEmpty {
                            Text("More Like This")
                                .font(.headline)
                                .foregroundStyle(.white)
                                .padding(.top, 8)
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(alignment: .top, spacing: 12) {
                                    ForEach(moreLikeThis) { item in
                                        Button {
                                            appState.openDetail(item)
                                        } label: {
                                            PosterCard(item: item, width: 110)
                                        }
                                        .buttonStyle(.pressScale)
                                    }
                                }
                            }
                        }

                        if let error { Text(error).foregroundStyle(.red) }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 16)
                    .padding(.bottom, 28)
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                // Pin content to the screen width so fill-images cannot widen the scroll view.
                .frame(width: page.size.width, alignment: .leading)
            }
        }
        .background(MovieMaxTheme.background.ignoresSafeArea())
        .navigationBarTitleDisplayMode(.inline)
        .task { await load() }
        .onReceive(NotificationCenter.default.publisher(for: .movieMaxLibraryDidChange)) { _ in
            Task { await refreshLibraryState() }
        }
        .sheet(isPresented: $showDownloadPicker) {
            DownloadPickerView(
                subjectId: detail?.subject?.subjectId ?? subjectId,
                detailPath: detail?.subject?.detailPath ?? detailPath,
                title: detail?.subject?.title ?? title,
                poster: detail?.subject?.coverUrl ?? cover,
                mediaType: detail?.subject?.subjectType ?? mediaType,
                season: isShow ? selectedSeason : 0,
                episode: isShow ? selectedEpisode : 0,
                episodeCount: detail?.seasons.first(where: { $0.season == selectedSeason })?.episodeCount ?? 0
            ) { message in
                toast = message
                appState.showToast(message)
            }
        }
    }

    private var metaRow: some View {
        let rating: String? = {
            guard let value = detail?.subject?.imdbRating, value > 0 else { return nil }
            return String(format: "IMDb %.1f", value)
        }()
        let items = [
            detail?.subject?.typeLabel ?? (isShow ? "Series" : "Movie"),
            detail?.subject?.year,
            rating,
            detail?.subject?.countryName.flatMap { $0.isEmpty ? nil : $0 },
        ].compactMap { $0 }

        return HStack(spacing: 8) {
            ForEach(Array(items.enumerated()), id: \.offset) { index, item in
                if index == 0 {
                    Text(item)
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(MovieMaxTheme.cyan.opacity(0.2))
                        .foregroundStyle(MovieMaxTheme.cyan)
                        .clipShape(Capsule())
                } else {
                    Text(item)
                        .font(.caption)
                        .foregroundStyle(MovieMaxTheme.grayText)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private var actionButtons: some View {
        let selectedInfo = detail?.seasons
            .first(where: { $0.season == selectedSeason })?
            .episodeInfo(selectedEpisode)
        let playBlocked = isShow && (selectedInfo?.isUnreleased == true)

        Button {
            guard !playBlocked else { return }
            startWatch(restart: false)
        } label: {
            Label(
                playBlocked ? (selectedInfo?.comingLabel ?? "Coming soon") : playLabel,
                systemImage: playBlocked ? "clock" : "play.fill"
            )
            .frame(maxWidth: .infinity)
            .padding(.vertical, 14)
            .background(playBlocked ? MovieMaxTheme.surface : MovieMaxTheme.cyan)
            .foregroundStyle(playBlocked ? MovieMaxTheme.grayText : .black)
            .clipShape(RoundedRectangle(cornerRadius: 10))
        }
        .buttonStyle(.pressScale)
        .disabled(playBlocked)

        HStack(spacing: 10) {
            if showRestart, !playBlocked {
                Button {
                    startWatch(restart: true)
                } label: {
                    Label("Restart", systemImage: "arrow.counterclockwise")
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(MovieMaxTheme.surface)
                        .foregroundStyle(.white)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                }
                .buttonStyle(.pressScale)
            }

            if let trailerURL = detail?.subject?.trailerUrl, !trailerURL.isEmpty {
                Button {
                    appState.openTrailer(
                        title: detail?.subject?.title ?? title,
                        url: trailerURL
                    )
                } label: {
                    Label("Trailer", systemImage: "film")
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(MovieMaxTheme.surface)
                        .foregroundStyle(.white)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                }
                .buttonStyle(.pressScale)
            }
        }

        HStack(spacing: 10) {
            Button {
                Task { await toggleMyList() }
            } label: {
                Label(
                    inMyList ? "In My List" : "My List",
                    systemImage: inMyList ? "checkmark" : "plus"
                )
                .frame(maxWidth: .infinity)
                .padding(.vertical, 12)
                .background(MovieMaxTheme.surface)
                .foregroundStyle(MovieMaxTheme.cyan)
                .clipShape(RoundedRectangle(cornerRadius: 10))
            }
            .buttonStyle(.pressScale)

            Button {
                showDownloadPicker = true
            } label: {
                Label("Download", systemImage: "arrow.down.circle")
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .background(MovieMaxTheme.surface)
                    .foregroundStyle(MovieMaxTheme.cyan)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
            }
            .buttonStyle(.pressScale)
        }
    }

    private var hasLogo: Bool {
        let logo = detail?.subject?.logoUrl?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return !logo.isEmpty
    }

    private func detailHero(width: CGFloat) -> some View {
        let heroURL = detail?.subject?.heroImageUrl ?? cover
        let logoURL = detail?.subject?.logoUrl?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let logoMaxWidth = max(120, width - 48)

        // Size comes from the clear frame; the poster is an overlay so scaledToFill
        // cannot inflate the ScrollView's content width.
        return Color.clear
            .frame(width: width, height: 380)
            .overlay {
                ZStack(alignment: .bottomLeading) {
                    RemotePoster(urlString: heroURL, title: detail?.subject?.title ?? title)
                        .frame(width: width, height: 380)
                        .clipped()

                    LinearGradient(
                        colors: [
                            Color.black.opacity(0.45),
                            .clear,
                            .clear,
                            Color.black.opacity(0.55),
                            Color.black.opacity(0.95),
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )

                    if !logoURL.isEmpty {
                        RemotePoster(urlString: logoURL, title: "", contentMode: .fit)
                            .frame(height: 56)
                            .frame(maxWidth: min(200, logoMaxWidth), alignment: .leading)
                            .shadow(color: .black.opacity(0.6), radius: 6, y: 2)
                            .padding(.leading, 16)
                            .padding(.trailing, 16)
                            .padding(.bottom, 18)
                    }
                }
            }
            .clipped()
            .background(MovieMaxTheme.background)
            .entranceFade(offsetY: 0)
    }

    private func canOpenStaff(_ member: CastMember) -> Bool {
        let id = member.id.trimmingCharacters(in: .whitespacesAndNewlines)
        return !id.isEmpty && !id.hasPrefix("cast-")
    }

    @ViewBuilder
    private func episodeGrid(_ seasons: [SeasonInfo]) -> some View {
        let season = seasons.first(where: { $0.season == selectedSeason })
        let count = season?.episodeCount ?? 0
        if count > 0 {
            let fallbackPoster = detail?.subject?.coverUrl ?? cover
            VStack(spacing: 0) {
                ForEach(1...count, id: \.self) { episode in
                    let info = season?.episodeInfo(episode)
                    let unreleased = info?.isUnreleased == true
                    Button {
                        selectedEpisode = episode
                        guard !unreleased else { return }
                        appState.openWatch(
                            subjectId: detail?.subject?.subjectId ?? subjectId,
                            detailPath: detail?.subject?.detailPath ?? detailPath,
                            title: detail?.subject?.title ?? title,
                            season: selectedSeason,
                            episode: episode,
                            poster: info?.stillUrl ?? fallbackPoster,
                            mediaType: 2
                        )
                    } label: {
                        HStack(alignment: .top, spacing: 12) {
                            ZStack {
                                AsyncImage(url: URL(string: info?.stillUrl ?? fallbackPoster)) { image in
                                    image.resizable().scaledToFill()
                                } placeholder: {
                                    ZStack {
                                        Rectangle().fill(MovieMaxTheme.surface)
                                        Text("E\(episode)")
                                            .font(.caption.bold())
                                            .foregroundStyle(MovieMaxTheme.cyan)
                                    }
                                }
                                .frame(width: 96, height: 54)
                                .clipped()
                                if unreleased {
                                    Color.black.opacity(0.45)
                                    Image(systemName: "clock")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(.white)
                                }
                            }
                            .frame(width: 96, height: 54)
                            .clipShape(RoundedRectangle(cornerRadius: 6))

                            VStack(alignment: .leading, spacing: 4) {
                                Text("\(episode). \(info?.displayTitle ?? "Episode \(episode)")")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(unreleased ? MovieMaxTheme.grayText : .white)
                                    .multilineTextAlignment(.leading)
                                    .lineLimit(2)
                                if let coming = info?.comingLabel {
                                    Text(coming)
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(MovieMaxTheme.cyan)
                                } else if let description = info?.description?.trimmingCharacters(in: .whitespacesAndNewlines),
                                          !description.isEmpty {
                                    Text(description)
                                        .font(.caption)
                                        .foregroundStyle(MovieMaxTheme.grayText)
                                        .multilineTextAlignment(.leading)
                                        .lineLimit(2)
                                }
                            }
                            Spacer(minLength: 0)
                        }
                        .padding(.vertical, 10)
                        .padding(.horizontal, 4)
                        .opacity(unreleased ? 0.72 : 1)
                        .background(selectedEpisode == episode ? MovieMaxTheme.cyan.opacity(0.12) : Color.clear)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                    }
                    .buttonStyle(.plain)
                    if episode < count {
                        Divider().overlay(Color.white.opacity(0.08))
                    }
                }
            }
        }
    }

    private func load() async {
        do {
            guard let loaded = try await ContentRepository().detail(
                detailPath: detailPath,
                subjectId: subjectId,
                mediaType: mediaType
            ) else {
                error = "Details unavailable"
                return
            }
            detail = loaded
            if let first = loaded.seasons.first?.season {
                selectedSeason = first
            }
            let id = loaded.subject?.subjectId ?? subjectId
            async let list = LibraryRepository().isInMyList(mediaId: id)
            async let hist = LibraryRepository().latestHistory(mediaId: id)
            inMyList = await list
            history = await hist
            if let history {
                if let s = history.season, s > 0 { selectedSeason = s }
                if let e = history.episode, e > 0 { selectedEpisode = e }
            }
            if let subject = loaded.subject {
                moreLikeThis = await ContentRepository().moreLikeThis(for: subject)
            } else {
                moreLikeThis = []
            }
        } catch {
            self.error = error.localizedDescription
        }
    }

    private func startWatch(restart: Bool) {
        let subject = detail?.subject
        let useHistory = !restart && history != nil
        let watchSeason: Int
        let watchEpisode: Int
        if isShow {
            if useHistory {
                watchSeason = history?.season ?? selectedSeason
                watchEpisode = history?.episode ?? selectedEpisode
            } else {
                watchSeason = selectedSeason
                watchEpisode = selectedEpisode
            }
        } else {
            watchSeason = 0
            watchEpisode = 0
        }
        appState.openWatch(
            subjectId: subject?.subjectId ?? subjectId,
            detailPath: subject?.detailPath ?? detailPath,
            title: subject?.title ?? title,
            season: watchSeason,
            episode: watchEpisode,
            poster: subject?.coverUrl ?? cover,
            mediaType: subject?.subjectType ?? mediaType,
            restart: restart
        )
    }

    private func toggleMyList() async {
        let subject = detail?.subject
        let item = MediaItem(
            id: subject?.subjectId ?? subjectId,
            title: subject?.title ?? title,
            coverUrl: subject?.coverUrl ?? cover,
            type: subject?.subjectType ?? mediaType,
            detailPath: subject?.detailPath ?? detailPath
        )
        let library = LibraryRepository()
        if inMyList {
            if await library.removeFromMyList(mediaId: item.id) {
                inMyList = false
                toast = "Removed from My List"
            }
        } else if await library.addToMyList(item: item) {
            inMyList = true
            toast = "Added to My List"
        }
    }

    private func refreshLibraryState() async {
        let id = detail?.subject?.subjectId ?? subjectId
        let library = LibraryRepository()
        async let list = library.isInMyList(mediaId: id)
        async let hist = library.latestHistory(mediaId: id)
        inMyList = await list
        history = await hist
    }
}

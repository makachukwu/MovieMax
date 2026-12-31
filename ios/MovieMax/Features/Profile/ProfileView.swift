import SwiftUI

struct ProfileView: View {
    @EnvironmentObject private var appState: AppState
    @State private var profile: UserProfile?
    @State private var loading = true
    @State private var saving = false
    @State private var showUsernameEditor = false
    @State private var showAvatarPicker = false
    @State private var draftUsername = ""

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                header
                identityBlock
                    .padding(.top, 8)
                    .padding(.bottom, 20)
                linksBlock
                    .padding(.bottom, 16)
                localDataNote
                Spacer(minLength: 40)
            }
        }
        .background(MovieMaxTheme.background.ignoresSafeArea())
        .task { await reload() }
        .onReceive(NotificationCenter.default.publisher(for: .movieMaxProfileDidChange)) { _ in
            Task { await reload() }
        }
        .sheet(isPresented: $showAvatarPicker) {
            AvatarPickerSheet(
                selected: profile?.avatarUrl,
                onSelect: { url in
                    showAvatarPicker = false
                    Task { await saveAvatar(url) }
                },
                onClose: { showAvatarPicker = false }
            )
            .presentationDetents([.medium])
            .presentationDragIndicator(.visible)
        }
        .alert("Change name", isPresented: $showUsernameEditor) {
            TextField("Username", text: $draftUsername)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            Button("Cancel", role: .cancel) {}
            Button("Save") {
                Task { await saveUsername(draftUsername) }
            }
        } message: {
            Text("This name appears on your profile.")
        }
    }

    private var header: some View {
        HStack {
            Text("Profile")
                .font(.largeTitle.bold())
                .foregroundStyle(.white)
            Spacer()
        }
        .padding(.horizontal, 20)
        .padding(.top, 12)
        .padding(.bottom, 8)
    }

    private var identityBlock: some View {
        VStack(spacing: 14) {
            if loading && profile == nil {
                ProgressView()
                    .tint(MovieMaxTheme.cyan)
                    .frame(height: 120)
            } else {
                ZStack(alignment: .bottomTrailing) {
                    avatarImage
                        .frame(width: 88, height: 88)
                        .clipShape(Circle())
                    Button {
                        showAvatarPicker = true
                    } label: {
                        Image(systemName: "pencil")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(.black)
                            .frame(width: 28, height: 28)
                            .background(MovieMaxTheme.cyan)
                            .clipShape(Circle())
                    }
                    .accessibilityLabel("Change profile picture")
                    .offset(x: 4, y: 4)
                }

                Button {
                    draftUsername = displayName
                    showUsernameEditor = true
                } label: {
                    HStack(spacing: 8) {
                        Text(displayName)
                            .font(.title2.bold())
                            .foregroundStyle(.white)
                        Image(systemName: "pencil")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(MovieMaxTheme.grayText)
                    }
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Edit name")

                Text("Saved on this device")
                    .font(.caption)
                    .foregroundStyle(MovieMaxTheme.grayText)

                if saving {
                    ProgressView()
                        .tint(MovieMaxTheme.cyan)
                        .scaleEffect(0.85)
                }
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 20)
    }

    private var avatarImage: some View {
        LocalAvatarView(preset: ProfileAvatars.preset(profile?.avatarUrl))
    }

    private var localDataNote: some View {
        HStack(spacing: 10) {
            Image(systemName: "iphone")
                .foregroundStyle(MovieMaxTheme.cyan)
            Text("Your list, watch history, and progress stay on this iPhone or iPad. No account needed.")
                .font(.caption)
                .foregroundStyle(MovieMaxTheme.grayText)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.horizontal, 20)
        .padding(.top, 4)
    }

    private var linksBlock: some View {
        VStack(spacing: 0) {
            profileLink(title: "Settings", systemImage: "gearshape.fill") {
                appState.path.append(.settings)
            }
            divider
            profileLink(title: "Downloads", systemImage: "arrow.down.circle.fill") {
                appState.path.append(.downloads)
            }
            divider
            profileLink(title: "AI", systemImage: "sparkles") {
                appState.path.append(.ai)
            }
            divider
            profileLink(title: "My List", systemImage: "heart.fill") {
                appState.path.append(.myList)
            }
        }
        .background(MovieMaxTheme.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .padding(.horizontal, 20)
    }

    private var divider: some View {
        Rectangle()
            .fill(Color.white.opacity(0.06))
            .frame(height: 1)
            .padding(.leading, 54)
    }

    private func profileLink(title: String, systemImage: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: systemImage)
                    .font(.body.weight(.semibold))
                    .foregroundStyle(MovieMaxTheme.cyan)
                    .frame(width: 24)
                Text(title)
                    .font(.body.weight(.medium))
                    .foregroundStyle(.white)
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(MovieMaxTheme.grayText)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 16)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var displayName: String {
        if let username = profile?.username?.trimmingCharacters(in: .whitespacesAndNewlines), !username.isEmpty {
            return username
        }
        return "MovieMax viewer"
    }

    private func reload() async {
        if profile == nil { loading = true }
        profile = await ProfileRepository().getProfile()
        loading = false
    }

    private func saveUsername(_ raw: String) async {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        saving = true
        let ok = await ProfileRepository().updateUsername(trimmed)
        if ok {
            profile?.username = trimmed
            appState.showToast("Name updated")
        } else {
            appState.showToast("Couldn’t update name")
        }
        saving = false
    }

    private func saveAvatar(_ avatarId: String) async {
        saving = true
        let ok = await ProfileRepository().updateAvatar(avatarId)
        if ok {
            profile?.avatarUrl = avatarId
            appState.showToast("Avatar updated")
        } else {
            appState.showToast("Couldn’t update avatar")
        }
        saving = false
    }
}

private struct LocalAvatarView: View {
    let preset: ProfileAvatarPreset

    var body: some View {
        GeometryReader { geo in
            ZStack {
                LinearGradient(
                    colors: preset.colors,
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
                Image(systemName: preset.symbol)
                    .font(.system(size: min(geo.size.width, geo.size.height) * 0.4, weight: .semibold))
                    .foregroundStyle(.white.opacity(0.92))
                    .shadow(color: .black.opacity(0.18), radius: 3, y: 2)
            }
        }
    }
}

private struct AvatarPickerSheet: View {
    let selected: String?
    let onSelect: (String) -> Void
    let onClose: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack {
                Text("Change avatar")
                    .font(.title3.bold())
                    .foregroundStyle(.white)
                Spacer()
                Button("Done", action: onClose)
                    .foregroundStyle(MovieMaxTheme.cyan)
            }
            Text("Choose a style")
                .font(.subheadline)
                .foregroundStyle(MovieMaxTheme.grayText)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 14) {
                    ForEach(ProfileAvatars.all) { preset in
                        Button {
                            onSelect(preset.id)
                        } label: {
                            ZStack {
                                LocalAvatarView(preset: preset)
                                    .frame(width: 72, height: 72)
                                    .clipShape(Circle())
                                if selected == preset.id {
                                    Circle()
                                        .stroke(MovieMaxTheme.cyan, lineWidth: 3)
                                        .frame(width: 78, height: 78)
                                }
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.vertical, 8)
            }
            Spacer(minLength: 0)
        }
        .padding(20)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(MovieMaxTheme.surface.ignoresSafeArea())
    }
}

struct SettingsView: View {
    @EnvironmentObject private var appState: AppState
    @ObservedObject private var playback = PlaybackSettingsStore.shared
    @State private var tmdbKeyDraft = AppConfig.storedTmdbAPIKey

    var body: some View {
        List {
            Section {
                SecureField("Paste your TMDB API key", text: $tmdbKeyDraft)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .onSubmit { saveTmdbKey() }
                Button {
                    saveTmdbKey()
                } label: {
                    Label("Save key", systemImage: "key.fill")
                }
                .disabled(tmdbKeyDraft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)

                if !AppConfig.storedTmdbAPIKey.isEmpty {
                    Button(role: .destructive) {
                        clearTmdbKey()
                    } label: {
                        Label("Remove saved key", systemImage: "trash")
                    }
                }
            } header: {
                Text("TMDB API key")
            } footer: {
                Text(AppConfig.storedTmdbAPIKey.isEmpty
                     ? "No key saved on this device. Create a free key at themoviedb.org/settings/api."
                     : "Stored on this device only and used for TMDB catalog requests.")
            }

            Section {
                ForEach(PlaybackQualityMode.allCases) { mode in
                    Button {
                        playback.qualityMode = mode
                    } label: {
                        HStack(alignment: .top, spacing: 12) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(mode.title)
                                    .foregroundStyle(.white)
                                Text(mode.detail)
                                    .font(.caption)
                                    .foregroundStyle(MovieMaxTheme.grayText)
                            }
                            Spacer()
                            if playback.qualityMode == mode {
                                Image(systemName: "checkmark")
                                    .foregroundStyle(MovieMaxTheme.cyan)
                            }
                        }
                    }
                    .listRowBackground(MovieMaxTheme.surface)
                }
            } header: {
                Text("Default quality / data saving")
            } footer: {
                Text("Applies when a title starts. You can still pick another quality in the player.")
            }

            Section {
                ForEach(SubtitleSize.allCases) { size in
                    Button {
                        playback.subtitleSize = size
                    } label: {
                        HStack(spacing: 12) {
                            Text(size.title)
                                .foregroundStyle(.white)
                            Spacer()
                            if playback.subtitleSize == size {
                                Image(systemName: "checkmark")
                                    .foregroundStyle(MovieMaxTheme.cyan)
                            }
                        }
                    }
                    .listRowBackground(MovieMaxTheme.surface)
                }
            } header: {
                Text("Subtitle size")
            } footer: {
                Text("Applies to streamed and downloaded subtitles. You can also change it from the Subtitles menu in the player.")
            }
        }
        .scrollContentBackground(.hidden)
        .background(MovieMaxTheme.background.ignoresSafeArea())
        .navigationTitle("Settings")
        .onAppear { tmdbKeyDraft = AppConfig.storedTmdbAPIKey }
    }

    private func saveTmdbKey() {
        let trimmed = tmdbKeyDraft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        AppConfig.storedTmdbAPIKey = trimmed
        tmdbKeyDraft = trimmed
        NotificationCenter.default.post(name: .movieMaxTmdbKeyDidChange, object: nil)
        appState.showToast("TMDB key saved")
    }

    private func clearTmdbKey() {
        AppConfig.storedTmdbAPIKey = ""
        tmdbKeyDraft = ""
        NotificationCenter.default.post(name: .movieMaxTmdbKeyDidChange, object: nil)
        appState.showToast("TMDB key removed")
    }
}

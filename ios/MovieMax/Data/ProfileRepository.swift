import Foundation
import SwiftUI

extension Notification.Name {
    static let movieMaxProfileDidChange = Notification.Name("MovieMaxProfileDidChange")
    static let movieMaxTmdbKeyDidChange = Notification.Name("MovieMaxTmdbKeyDidChange")
}

struct UserProfile: Hashable {
    var id: String
    var username: String?
    /// Local avatar preset id (not a remote URL).
    var avatarUrl: String?
}

struct ProfileAvatarPreset: Identifiable, Hashable {
    var id: String
    var colors: [Color]
    var symbol: String

    static func == (lhs: ProfileAvatarPreset, rhs: ProfileAvatarPreset) -> Bool {
        lhs.id == rhs.id
    }

    func hash(into hasher: inout Hasher) {
        hasher.combine(id)
    }
}

enum ProfileAvatars {
    static let all: [ProfileAvatarPreset] = [
        .init(id: "sunset", colors: [.orange, .pink], symbol: "sun.max.fill"),
        .init(id: "ocean", colors: [.cyan, .blue], symbol: "water.waves"),
        .init(id: "lime", colors: [.green, .mint], symbol: "leaf.fill"),
        .init(id: "violet", colors: [.purple, .indigo], symbol: "moon.stars.fill"),
        .init(id: "ember", colors: [.red, .orange], symbol: "flame.fill"),
    ]

    static let presets: [String] = all.map(\.id)
    static let fallback = all[0].id

    static func preset(_ id: String?) -> ProfileAvatarPreset {
        all.first { $0.id == id } ?? all[0]
    }
}

/// Profile details are local to this device — there is no account to sign in to.
struct ProfileRepository {
    private static let usernameKey = "moviemax.local.username"
    private static let avatarKey = "moviemax.local.avatar"

    func getProfile() async -> UserProfile {
        let username = UserDefaults.standard.string(forKey: Self.usernameKey)
        let avatar = UserDefaults.standard.string(forKey: Self.avatarKey)
        return UserProfile(
            id: DeviceIdentity.deviceId,
            username: username?.isEmpty == true ? nil : username,
            avatarUrl: avatar?.isEmpty == true ? nil : avatar
        )
    }

    @discardableResult
    func updateUsername(_ username: String) async -> Bool {
        let trimmed = username.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return false }
        UserDefaults.standard.set(trimmed, forKey: Self.usernameKey)
        NotificationCenter.default.post(name: .movieMaxProfileDidChange, object: nil)
        return true
    }

    @discardableResult
    func updateAvatar(_ avatarId: String) async -> Bool {
        guard ProfileAvatars.presets.contains(avatarId) else { return false }
        UserDefaults.standard.set(avatarId, forKey: Self.avatarKey)
        NotificationCenter.default.post(name: .movieMaxProfileDidChange, object: nil)
        return true
    }
}

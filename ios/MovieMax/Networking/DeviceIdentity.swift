import Foundation

/// Stable anonymous identifier for this installation.
///
/// MovieMax no longer has accounts. The content gateway uses this ID only to
/// rate-limit anonymous requests and keep playback sessions stable.
enum DeviceIdentity {
    private static let deviceKey = "moviemax.device_id"

    static var deviceId: String {
        if let existing = UserDefaults.standard.string(forKey: deviceKey), !existing.isEmpty {
            return existing
        }
        let value = UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased()
        UserDefaults.standard.set(value, forKey: deviceKey)
        return value
    }

    /// Removes credentials left behind by builds that still had accounts.
    static func clearLegacyCredentials() {
        let keys = [
            "moviemax.access_token",
            "moviemax.refresh_token",
            "moviemax.user_id",
            "moviemax.email",
        ]
        keys.forEach { UserDefaults.standard.removeObject(forKey: $0) }
    }
}

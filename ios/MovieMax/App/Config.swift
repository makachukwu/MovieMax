import Foundation

enum AppConfig {
    static let webBase = "https://hdepic.xyz"
    static let tmdbAPIKeyDefaultsKey = "MovieMax.TMDBAPIKey"

    /// Optional key entered in Settings. Stored locally on this device only.
    static var storedTmdbAPIKey: String {
        get {
            (UserDefaults.standard.string(forKey: tmdbAPIKeyDefaultsKey) ?? "")
                .trimmingCharacters(in: .whitespacesAndNewlines)
        }
        set {
            UserDefaults.standard.set(
                newValue.trimmingCharacters(in: .whitespacesAndNewlines),
                forKey: tmdbAPIKeyDefaultsKey
            )
        }
    }

    /// Supplied at build time through the `TMDB_API_KEY` build setting.
    /// A key saved in Settings overrides the build-time value.
    static var tmdbAPIKey: String {
        let saved = storedTmdbAPIKey
        if !saved.isEmpty { return saved }
        return (Bundle.main.object(forInfoDictionaryKey: "TMDBAPIKey") as? String ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }
    static let tmdbAPI = "https://api.themoviedb.org/3"
    static let tmdbImageBase = "https://image.tmdb.org/t/p"
    static let iosUserAgent =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 " +
        "(KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
}

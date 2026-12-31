import Foundation

enum AppConfig {
    static let webBase = "https://hdepic.xyz"
    /// Supplied at build time through the `TMDB_API_KEY` build setting.
    /// Do not commit API keys. See README.md for local setup.
    static let tmdbAPIKey =
        (Bundle.main.object(forInfoDictionaryKey: "TMDBAPIKey") as? String ?? "")
        .trimmingCharacters(in: .whitespacesAndNewlines)
    static let tmdbAPI = "https://api.themoviedb.org/3"
    static let tmdbImageBase = "https://image.tmdb.org/t/p"
    static let iosUserAgent =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 " +
        "(KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
}

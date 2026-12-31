import Foundation

/// ScoreSwiss FAWA streams need fawanews.sc Referer/Origin — same as TV/Android `FawaClient`.
enum FawaClient {
    private static let defaultReferer = "http://www.fawanews.sc/"
    private static let defaultOrigin = "http://www.fawanews.sc/"
    private static let defaultUserAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private static let fawaIPHost = try! NSRegularExpression(pattern: #"193\.47\.62\.\d+"#)

    static func isFawaMatch(_ match: LiveMatch) -> Bool {
        match.name.localizedCaseInsensitiveContains("(FAWA)")
            || match.referrer.localizedCaseInsensitiveContains("fawanews")
            || isFawaHost(match.link)
    }

    static func isProxiedURL(_ url: String) -> Bool {
        guard let parsed = URL(string: url) else { return false }
        let path = parsed.path
        return path == "/stream" || path.hasSuffix("/stream")
    }

    static func resolvePlayback(_ match: LiveMatch) -> LivePlayback {
        let unwrapped = unwrapProxy(match.link)
        let headers = playbackHeaders(
            referrer: match.referrer,
            origin: match.origin,
            userAgent: match.userAgent
        )
        return LivePlayback(url: unwrapped, headers: headers, fallbackURL: nil)
    }

    static func isFawaHost(_ url: String) -> Bool {
        let lower = url.lowercased()
        if lower.contains("fawanews") || lower.contains("rtmpcdn.com") { return true }
        let range = NSRange(lower.startIndex..<lower.endIndex, in: lower)
        return fawaIPHost.firstMatch(in: lower, range: range) != nil
    }

    static func unwrapProxy(_ url: String) -> String {
        let raw = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty, isProxiedURL(raw),
              let parsed = URLComponents(string: raw),
              let target = parsed.queryItems?.first(where: { $0.name == "url" })?.value,
              !target.isEmpty
        else { return raw }
        return target
    }

    private static func playbackHeaders(
        referrer: String,
        origin: String,
        userAgent: String
    ) -> [String: String] {
        [
            "Referer": referrer.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                ? defaultReferer : referrer,
            "Origin": origin.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                ? defaultOrigin : origin,
            "User-Agent": userAgent.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                ? defaultUserAgent : userAgent,
            "Accept": "*/*",
        ]
    }

}

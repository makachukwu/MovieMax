import Foundation

/// BBNaija live from TheMemeTv — same as MovieMax-TV `TheMemeTvClient`.
enum TheMemeTvClient {
    private static let apiURL = URL(string: "https://thememetv.xyz/admin_panel/public/api/section_detail")!
    private static let liveSectionId = 15
    private static let league = "BBNaija"
    private static let userAgent =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    static func fetchBbnaijaMatches() async -> [LiveMatch] {
        do {
            var request = URLRequest(url: apiURL)
            request.httpMethod = "POST"
            request.setValue("application/json", forHTTPHeaderField: "Accept")
            request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
            request.httpBody = "section_id=\(liveSectionId)&user_id=0&page_no=1".data(using: .utf8)
            request.timeoutInterval = 15
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
                return []
            }
            guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                return []
            }
            let items: [[String: Any]]
            if let array = root["result"] as? [[String: Any]] {
                items = array
            } else if let result = root["result"] as? [String: Any],
                      let dataRows = result["data"] as? [[String: Any]] {
                items = dataRows
            } else {
                items = []
            }
            return items.compactMap(itemToMatch)
        } catch {
            return []
        }
    }

    private static func itemToMatch(_ item: [String: Any]) -> LiveMatch? {
        let name = JSONValue.string(item, "name") ?? ""
        guard isBbnaija(name) else { return nil }
        let uploadType = JSONValue.string(item, "video_upload_type") ?? ""
        let streamURL = pickStreamURL(item)
        let isLive = uploadType == "live_stream_url" || streamURL.lowercased().contains(".m3u8")
        guard isLive, !streamURL.isEmpty else { return nil }
        let itemId = JSONValue.string(item, "id") ?? (JSONValue.int(item, "id").map(String.init) ?? "")
        guard !itemId.isEmpty else { return nil }
        return LiveMatch(
            id: "bbnaija-\(itemId)",
            name: cleanTitle(name),
            time: "Live",
            startTime: "Live",
            league: league,
            logo: JSONValue.string(item, "landscape") ?? JSONValue.string(item, "thumbnail") ?? "",
            link: streamURL,
            referrer: "",
            origin: "",
            userAgent: userAgent,
            cookie: ""
        )
    }

    private static func isBbnaija(_ name: String) -> Bool {
        name.range(of: #"big\s*brother|bbnaija|bb\s*naija"#, options: [.regularExpression, .caseInsensitive]) != nil
    }

    private static func cleanTitle(_ name: String) -> String {
        let cleaned = name.replacingOccurrences(
            of: #"^[\W_🔴🟢🟡]+"#,
            with: "",
            options: .regularExpression
        ).trimmingCharacters(in: .whitespacesAndNewlines)
        return cleaned.isEmpty ? (name.isEmpty ? "BBNaija Live" : name) : cleaned
    }

    private static func pickStreamURL(_ item: [String: Any]) -> String {
        for key in ["video_1080", "video_720", "video_480", "video_320"] {
            if let value = JSONValue.string(item, key), value.hasPrefix("http") {
                return value
            }
        }
        return ""
    }
}

import Foundation

/// Football / sports live streams.
///
/// FawaNews is the primary source because it carries the full schedule and every
/// channel; ScoreSwiss only exposes a partial subset. If FawaNews is unavailable,
/// fall back to the ScoreSwiss API.
enum ScoreSwissClient {
    private static let url = URL(string: "https://api.scoreswiss.com/matches")!

    static func fetchMatches() async -> [LiveMatch] {
        let fawa = await FawaNewsClient.shared.fetchMatches()
        if !fawa.isEmpty {
            print("FawaNews primary matches=\(fawa.count)")
            return fawa
        }
        let scoreSwiss = await fetchScoreSwissMatches()
        print("FawaNews empty — ScoreSwiss fallback matches=\(scoreSwiss.count)")
        return scoreSwiss
    }

    private static func fetchScoreSwissMatches() async -> [LiveMatch] {
        do {
            var request = URLRequest(url: url)
            request.setValue("application/json", forHTTPHeaderField: "Accept")
            request.timeoutInterval = 15
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
                return []
            }
            let json = try JSONSerialization.jsonObject(with: data)
            let items = (json as? [[String: Any]])
                ?? ((json as? [String: Any])?["matches"] as? [[String: Any]])
                ?? []
            return items.compactMap(parse).filter { !$0.link.isEmpty }
        } catch {
            return []
        }
    }

    private static func parse(_ json: [String: Any]) -> LiveMatch? {
        let link = JSONValue.string(json, "stream_url")
            ?? JSONValue.string(json, "link")
            ?? JSONValue.string(json, "url")
            ?? ""
        guard !link.isEmpty else { return nil }
        let id = JSONValue.string(json, "id") ?? link
        return LiveMatch(
            id: id,
            name: JSONValue.string(json, "title") ?? JSONValue.string(json, "name") ?? "Live Sports",
            time: JSONValue.string(json, "time") ?? "",
            startTime: JSONValue.string(json, "scheduled_time") ?? "",
            league: JSONValue.string(json, "league") ?? "",
            logo: JSONValue.string(json, "thumbnail") ?? JSONValue.string(json, "logo") ?? "",
            link: link,
            referrer: JSONValue.string(json, "referrer") ?? JSONValue.string(json, "referer") ?? "",
            origin: JSONValue.string(json, "origin") ?? "",
            userAgent: JSONValue.string(json, "user_agent") ?? "",
            cookie: JSONValue.string(json, "cookie") ?? ""
        )
    }
}

import Foundation

/// SportyTV live — same as MovieMax-TV `SportyTvClient` (list + signed playback).
enum SportyTvClient {
    private static let baseURL = "https://sporty.com"
    private static let matchURLBase = "sportytv://"
    private static let league = "SportyTV"
    private static let successCode = 10_000
    private static let tzOffset = "+01:00"
    private static let appVersion = "2.36.1"
    static let userAgent = "okhttp/4.12.0"

    static func fetchMatches() async -> [LiveMatch] {
        let events = await collectEvents()
        var fallbackThumb = ""
        let eventMatches = events.compactMap { event -> LiveMatch? in
            guard let match = eventToMatch(event) else { return nil }
            if fallbackThumb.isEmpty, !match.logo.isEmpty { fallbackThumb = match.logo }
            return match
        }
        return [channel247(thumbnail: fallbackThumb)] + eventMatches
    }

    static func isSportyMatch(_ match: LiveMatch) -> Bool {
        matchId(from: match) != nil
    }

    static func matchId(from match: LiveMatch) -> String? {
        if match.id.hasPrefix("sportytv-") { return match.id }
        if let found = match.link.range(of: #"sportytv-[A-Za-z0-9_-]+"#, options: .regularExpression) {
            return String(match.link[found])
        }
        return nil
    }

    static func resolvePlayback(_ match: LiveMatch) async -> LivePlayback? {
        guard let matchId = matchId(from: match) else { return nil }
        let path: String
        if matchId == "sportytv-channel247" {
            path = "/api/media/v3/sporty-tv/stream?userTimeZone=\(tzOffset.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? tzOffset)"
        } else {
            let videoId = String(matchId.dropFirst("sportytv-".count))
            guard !videoId.isEmpty else { return nil }
            path = "/api/media/v3/sporty-tv/video/\(videoId)"
        }
        guard let data = await sportyGetData(path),
              let payload = data as? [String: Any],
              let extracted = extractPlayback(payload)
        else { return nil }
        return LivePlayback(url: extracted.url, headers: playbackHeaders(cookie: extracted.cookie), fallbackURL: nil)
    }

    // MARK: - List

    private static func collectEvents() async -> [[String: Any]] {
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(identifier: "Africa/Lagos")
        formatter.dateFormat = "yyyy-MM-dd"
        let today = formatter.string(from: Date())

        async let carousel = sportyGetList("/api/media/v3/sporty-tv/events/carousel")
        async let byDate = sportyGetList(
            "/api/media/v3/sporty-tv/events/by-date?date=\(today)&userTimeZone=\(tzOffset.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? tzOffset)"
        )
        var events: [String: [String: Any]] = [:]
        for batch in await [carousel, byDate] {
            for item in batch {
                let status = (JSONValue.string(item, "liveStreamStatus") ?? "").uppercased()
                guard status == "LIVE" || status == "SCHEDULED" else { continue }
                guard let eventId = JSONValue.string(item, "id")?.trimmingCharacters(in: .whitespacesAndNewlines),
                      !eventId.isEmpty
                else { continue }
                if events[eventId] == nil { events[eventId] = item }
            }
        }
        return events.values.sorted { lhs, rhs in
            let lLive = (JSONValue.string(lhs, "liveStreamStatus") ?? "").uppercased() == "LIVE"
            let rLive = (JSONValue.string(rhs, "liveStreamStatus") ?? "").uppercased() == "LIVE"
            if lLive != rLive { return lLive && !rLive }
            return (eventTimestamp(lhs) ?? 0) < (eventTimestamp(rhs) ?? 0)
        }
    }

    private static func channel247(thumbnail: String) -> LiveMatch {
        LiveMatch(
            id: "sportytv-channel247",
            name: "SportyTV 24/7",
            time: "Live",
            startTime: "Live",
            league: league,
            logo: thumbnail,
            link: matchURLBase + "sportytv-channel247",
            referrer: "",
            origin: "",
            userAgent: userAgent,
            cookie: ""
        )
    }

    private static func eventToMatch(_ event: [String: Any]) -> LiveMatch? {
        guard let eventId = JSONValue.string(event, "id")?.trimmingCharacters(in: .whitespacesAndNewlines),
              !eventId.isEmpty
        else { return nil }
        let status = (JSONValue.string(event, "liveStreamStatus") ?? "").uppercased()
        let title = (JSONValue.string(event, "title") ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let startLabel = formatStartTime(event)
        let timeLabel = status == "LIVE" ? "Live" : (startLabel.isEmpty ? "Upcoming" : startLabel)
        let matchId = "sportytv-\(eventId)"
        return LiveMatch(
            id: matchId,
            name: title.isEmpty ? "SportyTV Live" : title,
            time: timeLabel,
            startTime: startLabel.isEmpty ? timeLabel : startLabel,
            league: league,
            logo: pickThumbnail(event) ?? "",
            link: matchURLBase + matchId,
            referrer: "",
            origin: "",
            userAgent: userAgent,
            cookie: ""
        )
    }

    private static func pickThumbnail(_ event: [String: Any]) -> String? {
        if let thumbs = event["thumbnails"] as? [String: Any] {
            for key in ["web", "wap"] {
                if let value = thumbs[key] as? String, value.hasPrefix("http") { return value }
            }
        }
        for key in ["heroImage", "thumbnail", "image"] {
            if let value = JSONValue.string(event, key), value.hasPrefix("http") { return value }
        }
        return nil
    }

    private static func formatStartTime(_ event: [String: Any]) -> String {
        let status = (JSONValue.string(event, "liveStreamStatus") ?? "").uppercased()
        if status == "LIVE" { return "Live" }
        guard let ts = eventTimestamp(event) else {
            return status.isEmpty ? "Upcoming" : status.capitalized
        }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(secondsFromGMT: 0)
        formatter.dateFormat = "HH:mm"
        return formatter.string(from: Date(timeIntervalSince1970: TimeInterval(ts)))
    }

    private static func eventTimestamp(_ event: [String: Any]) -> Int64? {
        guard let raw = event["liveStreamStartTime"] else { return nil }
        let ts: Int64?
        if let number = raw as? NSNumber {
            ts = number.int64Value
        } else if let text = raw as? String {
            ts = Int64(text)
        } else {
            ts = nil
        }
        guard let value = ts else { return nil }
        return value > 10_000_000_000 ? value / 1000 : value
    }

    // MARK: - HTTP

    private static func sportyGetList(_ path: String) async -> [[String: Any]] {
        guard let data = await sportyGetData(path) else { return [] }
        return data as? [[String: Any]] ?? []
    }

    private static func sportyGetData(_ path: String) async -> Any? {
        guard let url = URL(string: baseURL + path) else { return nil }
        var request = URLRequest(url: url)
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        request.setValue("sporty-tv", forHTTPHeaderField: "Sporty-Brand")
        request.setValue("android", forHTTPHeaderField: "Platform")
        request.setValue(appVersion, forHTTPHeaderField: "App-Version")
        request.setValue(DeviceIdentity.deviceId, forHTTPHeaderField: "Device-Id")
        request.setValue("google-play-store", forHTTPHeaderField: "download-source")
        request.setValue("ng", forHTTPHeaderField: "country-code")
        request.setValue("en", forHTTPHeaderField: "accept-language")
        request.setValue("Pixel 7", forHTTPHeaderField: "PhoneModel")
        request.timeoutInterval = 15
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode),
                  let root = try JSONSerialization.jsonObject(with: data) as? [String: Any]
            else { return nil }
            guard JSONValue.int(root, "bizCode") == successCode else { return nil }
            return root["data"]
        } catch {
            return nil
        }
    }

    private static func extractPlayback(_ payload: [String: Any]) -> (url: String, cookie: String)? {
        if payload["limitReached"] as? Bool == true { return nil }
        let signed = payload["signedQueryParams"] as? [String: Any]
        let cookie = cloudFrontCookie(signed)
        let inner = payload["data"] as? [String: Any]
        let rawURL = (inner?["url"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
            ?? JSONValue.string(payload, "streamUrl")
            ?? JSONValue.string(payload, "url")
        guard let rawURL, rawURL.hasPrefix("http") else { return nil }
        return (appendSignedParams(rawURL, signed: signed), cookie)
    }

    private static func cloudFrontCookie(_ signed: [String: Any]?) -> String {
        guard let signed else { return "" }
        return [
            ("Policy", "CloudFront-Policy"),
            ("Signature", "CloudFront-Signature"),
            ("Key-Pair-Id", "CloudFront-Key-Pair-Id"),
        ].compactMap { src, dst in
            guard let value = signed[src] as? String, !value.isEmpty else { return nil }
            return "\(dst)=\(value)"
        }.joined(separator: "; ")
    }

    private static func appendSignedParams(_ url: String, signed: [String: Any]?) -> String {
        guard let signed else { return url }
        if url.contains("Policy=") || url.contains("Signature=") || url.contains("Key-Pair-Id=") {
            return url
        }
        let params = ["Policy", "Signature", "Key-Pair-Id"].compactMap { key -> String? in
            guard let value = signed[key] as? String, !value.isEmpty else { return nil }
            let encoded = value.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? value
            return "\(key)=\(encoded)"
        }
        guard !params.isEmpty else { return url }
        return url.contains("?") ? "\(url)&\(params.joined(separator: "&"))" : "\(url)?\(params.joined(separator: "&"))"
    }

    private static func playbackHeaders(cookie: String) -> [String: String] {
        var headers: [String: String] = [
            "User-Agent": userAgent,
            "Accept": "*/*",
            "Referer": "\(baseURL)/",
            "Origin": baseURL,
        ]
        if !cookie.isEmpty { headers["Cookie"] = cookie }
        return headers
    }
}

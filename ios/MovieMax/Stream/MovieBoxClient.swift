import CryptoKit
import Foundation

/// Direct MovieBox / Lookr client.
///
/// Ported from HDEPIC-BACKEND's `lookr_play.py` and `lookr_discovery.py`.
/// Resolves TMDB titles to Lookr subject ids, then fetches play-info and
/// captions without any MovieMax backend in the middle.
actor MovieBoxClient {
    static let shared = MovieBoxClient()

    private let apiHost = "https://api.lookr.cloud"
    private var subjectCache: [String: String] = [:]

    private struct Candidate {
        var id: String
        var title: String
        var type: Int?
        var year: String?
        var hasResource: Bool
    }

    func fetchMediaFiles(
        subjectId: String,
        tmdbId: Int?,
        tv: Bool,
        season: Int,
        episode: Int
    ) async -> MediaFiles? {
        guard let lookrId = await resolveSubjectId(
            subjectId: subjectId,
            tmdbId: tmdbId,
            tv: tv
        ) else { return nil }

        let deviceId = Self.md5(UUID().uuidString.lowercased())
        guard let play = await fetchPlayInfo(
            subjectId: lookrId,
            season: season,
            episode: episode,
            deviceId: deviceId
        ) else { return nil }

        let sources = makeSources(from: play.streams)
        guard !sources.isEmpty else { return nil }

        let captions = await fetchCaptions(
            subjectId: lookrId,
            streams: play.streams,
            season: season,
            episode: episode,
            deviceId: deviceId
        )

        return MediaFiles(
            sources: sources,
            captions: captions,
            audioTracks: [],
            title: play.title,
            poster: nil
        )
    }

    // MARK: - TMDB → Lookr subject

    private func resolveSubjectId(subjectId: String, tmdbId: Int?, tv: Bool) async -> String? {
        if let numeric = Self.numericSubjectId(subjectId) {
            return numeric
        }
        guard let tmdb = tmdbId ?? StreamTmdbIds.parse(subjectId), tmdb > 0 else {
            return nil
        }

        let key = "\(tmdb)|\(tv ? "tv" : "movie")"
        if let cached = subjectCache[key] {
            return cached
        }
        guard let info = await TmdbBrowseClient.fetchBasicInfo(tmdbId: tmdb, tv: tv) else {
            return nil
        }

        var titles = [info.title]
        if let original = info.originalTitle,
           !original.isEmpty,
           original.caseInsensitiveCompare(info.title) != .orderedSame {
            titles.append(original)
        }

        for title in titles {
            if let match = await findSubject(title: title, year: info.year, tv: tv) {
                if subjectCache.count >= 150 {
                    subjectCache.removeAll(keepingCapacity: true)
                }
                subjectCache[key] = match
                return match
            }
        }
        return nil
    }

    private func findSubject(title: String, year: String?, tv: Bool) async -> String? {
        var candidates = await search(title: title, tv: tv)
        if bestMatch(in: candidates, title: title, year: year, tv: tv) == nil {
            candidates += await search(title: title, tv: nil)
        }
        return bestMatch(in: candidates, title: title, year: year, tv: tv)
    }

    private func search(title: String, tv: Bool?) async -> [Candidate] {
        var body: [String: Any] = [
            "keyword": title,
            "page": 1,
            "perPage": 12,
        ]
        if let tv {
            body["subjectType"] = tv ? 2 : 1
        }

        if let data = try? await requestJSON(
            path: "/wefeed-gogo-bff/subject/search",
            method: "POST",
            body: body
        ) {
            let items = parseCandidates(data)
            if !items.isEmpty { return items }
        }

        // Some Lookr rollouts only expose the v3 search route.
        let v3Body: [String: Any] = [
            "keyword": title,
            "page": 1,
            "perPage": 12,
        ]
        if let data = try? await requestJSON(
            path: "/wefeed-gogo-bff/subject/search/v3",
            method: "POST",
            body: v3Body
        ) {
            return parseCandidates(data)
        }
        return []
    }

    private func parseCandidates(_ payload: Any) -> [Candidate] {
        guard let root = payload as? [String: Any] else { return [] }
        let items = (root["items"] as? [[String: Any]])
            ?? (root["cards"] as? [[String: Any]])
            ?? []
        return items.compactMap { item in
            let source = (item["subject"] as? [String: Any]) ?? item
            guard let id = Self.text(source["subjectId"]) ?? Self.text(source["id"]),
                  !id.isEmpty,
                  let title = Self.text(source["title"]) ?? Self.text(source["name"]),
                  !title.isEmpty
            else { return nil }
            let release = Self.text(source["releaseDate"]) ?? Self.text(item["releaseDate"])
            let resource = (source["hasResource"] as? Bool)
                ?? (item["hasResource"] as? Bool)
                ?? true
            return Candidate(
                id: id,
                title: title,
                type: Self.int(source["subjectType"]) ?? Self.int(item["subjectType"]),
                year: release.map { String($0.prefix(4)) },
                hasResource: resource
            )
        }
    }

    private func bestMatch(in candidates: [Candidate], title: String, year: String?, tv: Bool) -> String? {
        let query = Self.normalized(title)
        let queryTokens = Set(query.split(separator: " "))
        let expectedYear = year.flatMap(Int.init)

        var best: (id: String, score: Int)?
        for candidate in candidates {
            guard candidate.hasResource else { continue }
            if let type = candidate.type, type != 0 {
                let candidateIsTV = type == 2 || type == 3
                guard candidateIsTV == tv else { continue }
            }

            let name = Self.normalized(candidate.title)
            var score = 0
            if name == query {
                score = 100
            } else if name.contains(query) || query.contains(name) {
                score = 72
            } else {
                let tokens = Set(name.split(separator: " "))
                let overlap = queryTokens.intersection(tokens).count
                let ratio = Double(overlap) / Double(max(queryTokens.count, 1))
                if ratio >= 0.75 {
                    score = 60
                } else if ratio >= 0.5 {
                    score = 40
                } else {
                    continue
                }
            }

            if let expectedYear {
                if let raw = candidate.year, let candidateYear = Int(raw) {
                    if candidateYear == expectedYear {
                        score += 30
                    } else if abs(candidateYear - expectedYear) <= 1 {
                        score += 10
                    } else {
                        score -= 25
                    }
                }
            }
            if candidate.hasResource { score += 5 }

            if score > (best?.score ?? 0) {
                best = (candidate.id, score)
            }
        }

        guard let best, best.score >= 65 else { return nil }
        return best.id
    }

    // MARK: - Lookr playback

    private struct PlayInfo {
        var streams: [[String: Any]]
        var title: String?
    }

    private func fetchPlayInfo(
        subjectId: String,
        season: Int,
        episode: Int,
        deviceId: String
    ) async -> PlayInfo? {
        guard let payload = try? await requestJSON(
            path: "/wefeed-gogo-bff/subject/play-info",
            method: "GET",
            query: [
                "subjectId": subjectId,
                "se": "\(max(season, 0))",
                "ep": "\(max(episode, 0))",
                "onlyRes": "true",
            ],
            deviceId: deviceId
        ), let root = payload as? [String: Any] else { return nil }
        let streams = root["streams"] as? [[String: Any]] ?? []
        guard !streams.isEmpty else { return nil }
        return PlayInfo(streams: streams, title: Self.text(root["title"]))
    }

    private func makeSources(from streams: [[String: Any]]) -> [VideoSource] {
        var seen = Set<String>()
        return streams.compactMap { stream in
            guard let rawURL = Self.text(stream["url"]),
                  !rawURL.isEmpty,
                  seen.insert(rawURL).inserted
            else { return nil }
            let format = Self.text(stream["format"])
            let lower = format?.lowercased() ?? ""
            let isM3U8 = lower.contains("m3u8")
                || lower.contains("hls")
                || VideoSource.looksLikeHLS(rawURL)
            return VideoSource(
                url: rawURL,
                downloadUrl: rawURL,
                resolution: VideoSource.parseResolution(stream["resolutions"] ?? stream["resolution"]),
                size: VideoSource.parseSize(stream["size"]),
                isM3U8: isM3U8,
                headers: Self.playbackHeaders(for: rawURL),
                provider: VideoSource.moviebox,
                format: format,
                codecName: Self.text(stream["codecName"])
            )
        }
    }

    private func fetchCaptions(
        subjectId: String,
        streams: [[String: Any]],
        season: Int,
        episode: Int,
        deviceId: String
    ) async -> [CaptionTrack] {
        guard let resource = streams.max(by: {
            (Int(VideoSource.parseResolution($0["resolutions"] ?? $0["resolution"])) ?? 0)
                < (Int(VideoSource.parseResolution($1["resolutions"] ?? $1["resolution"])) ?? 0)
        }), let resourceId = Self.text(resource["id"]),
           let payload = try? await requestJSON(
                path: "/wefeed-gogo-bff/subject/get-ext-captions",
                method: "GET",
                query: [
                    "subjectId": subjectId,
                    "resourceId": resourceId,
                    "se": "\(max(season, 0))",
                    "ep": "\(max(episode, 0))",
                ],
                deviceId: deviceId
           ),
           let root = payload as? [String: Any] else { return [] }

        let rows = root["extCaptions"] as? [[String: Any]] ?? []
        var seen = Set<String>()
        return rows.compactMap { row in
            guard let url = Self.text(row["url"]),
                  !url.isEmpty,
                  seen.insert(url).inserted
            else { return nil }
            let language = Self.text(row["lan"]) ?? ""
            let name = Self.text(row["lanName"]) ?? language
            return CaptionTrack(
                url: url,
                language: language,
                languageName: name.isEmpty ? "Subtitle" : name,
                provider: VideoSource.moviebox
            )
        }
    }

    // MARK: - Networking

    private func requestJSON(
        path: String,
        method: String,
        query: [String: String]? = nil,
        body: [String: Any]? = nil,
        deviceId: String? = nil
    ) async throws -> Any {
        guard var components = URLComponents(string: apiHost + path) else {
            throw APIError.invalidURL
        }
        if let query, !query.isEmpty {
            components.queryItems = query.map { URLQueryItem(name: $0.key, value: $0.value) }
        }
        guard let url = components.url else { throw APIError.invalidURL }

        var request = URLRequest(url: url)
        request.httpMethod = method
        request.timeoutInterval = 20
        Self.lookrHeaders(deviceId: deviceId ?? Self.md5(UUID().uuidString.lowercased()))
            .forEach { request.setValue($0.value, forHTTPHeaderField: $0.key) }
        if let body {
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }

        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
            throw APIError.http((response as? HTTPURLResponse)?.statusCode ?? 0, "Lookr unavailable")
        }
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw APIError.decoding
        }
        let code = (root["code"] as? NSNumber)?.intValue ?? 1
        guard code == 0 else {
            throw APIError.message(Self.text(root["message"]) ?? "Lookr request failed")
        }
        return root["data"] ?? [:]
    }

    private static func lookrHeaders(deviceId: String) -> [String: String] {
        let timestamp = String(Int(Date().timeIntervalSince1970 * 1000))
        let signature = md5(String(timestamp.reversed()))
        let clientInfo: [String: Any] = [
            "package_name": "com.wecloud.lookr",
            "version_name": "3.0.15",
            "version_code": 315,
            "os": "android",
            "os_version": "14",
            "device_id": deviceId,
            "install_store": "gp",
            "brand": "Google",
            "model": "Pixel 7",
            "system_language": "en",
            "net": "NETWORK_WIFI",
            "region": "US",
            "timezone": "America/New_York",
            "sp_code": "",
        ]
        let info = (try? JSONSerialization.data(withJSONObject: clientInfo))
            .flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
        return [
            "LR-Client-Token": "\(timestamp),\(signature)",
            "X-Client-Info": info,
            "X-Client-Status": "1",
            "Accept": "application/json",
            "User-Agent": "okhttp/4.12.0",
        ]
    }

    /// Direct CDN playback headers — mirrors HDEPIC-BACKEND constants.py.
    private static func playbackHeaders(for url: String) -> [String: String] {
        let host = URL(string: url)?.host?.lowercased() ?? ""
        if host == "bcdnxw.hakunaymatata.com" || host.hasSuffix(".bcdnxw.hakunaymatata.com") {
            return [
                "Accept": "*/*",
                "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/123.0.0.0 Safari/537.36",
                "Origin": "https://netfilm.world",
                "Referer": "https://netfilm.world/",
            ]
        }
        let sheguMarkers = ["movieboxnoob.", "shegu.", "bright67.", "cinejoy.", "wing.", "solarpanelcleaning."]
        if sheguMarkers.contains(where: { host.contains($0) }) {
            return [
                "Accept": "*/*",
                "User-Agent": AppConfig.iosUserAgent,
                "Origin": "https://cinejoy.pk",
                "Referer": "https://cinejoy.pk/",
            ]
        }
        return [
            "Accept": "*/*",
            "User-Agent": "okhttp/4.12.0",
        ]
    }

    // MARK: - Helpers

    private static func numericSubjectId(_ raw: String) -> String? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty, trimmed.allSatisfy(\.isNumber), trimmed.count >= 6 {
            return trimmed
        }
        if let components = URLComponents(string: trimmed),
           let id = components.queryItems?.first(where: { $0.name == "id" })?.value,
           id.allSatisfy(\.isNumber), id.count >= 6 {
            return id
        }
        return nil
    }

    private static func normalized(_ value: String) -> String {
        value
            .folding(options: [.caseInsensitive, .diacriticInsensitive], locale: .current)
            .replacingOccurrences(of: "&", with: " and ")
            .components(separatedBy: CharacterSet.alphanumerics.inverted)
            .filter { !$0.isEmpty }
            .joined(separator: " ")
    }

    private static func text(_ value: Any?) -> String? {
        guard let value, !(value is NSNull) else { return nil }
        if let text = value as? String {
            let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
            return trimmed.isEmpty ? nil : trimmed
        }
        if let number = value as? NSNumber {
            return number.stringValue
        }
        return nil
    }

    private static func int(_ value: Any?) -> Int? {
        if let number = value as? NSNumber { return number.intValue }
        if let text = value as? String { return Int(text) }
        return nil
    }

    private static func md5(_ value: String) -> String {
        Insecure.MD5.hash(data: Data(value.utf8))
            .map { String(format: "%02x", $0) }
            .joined()
    }
}

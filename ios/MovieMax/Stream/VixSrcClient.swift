import Foundation

enum VixSrcClient {
    static let baseURL = "https://vixsrc.to"
    static let lang = "en"
    static let userAgent = AppConfig.iosUserAgent

    struct Playlist {
        var playlistURL: String
        var referer: String
        var variants: [Variant]
        var captions: [CaptionTrack]
        var audioTracks: [StreamAudioTrack]
    }

    struct Variant {
        var url: String
        var resolution: String
        var bandwidth: Int64
    }

    static func fetchPlaylist(tmdbId: Int, tv: Bool, season: Int, episode: Int) async -> Playlist? {
        guard tmdbId > 0 else { return nil }
        do {
            let apiPath = tv
                ? "api/tv/\(tmdbId)/\(max(season, 1))/\(max(episode, 1))?lang=\(lang)"
                : "api/movie/\(tmdbId)?lang=\(lang)"
            let apiBody = try await httpGet(
                url: "\(baseURL)/\(apiPath)",
                referer: "\(baseURL)/",
                origin: baseURL,
                accept: "application/json, text/plain, */*",
                xhr: true
            )
            guard let apiJSON = try JSONSerialization.jsonObject(with: Data(apiBody.utf8)) as? [String: Any],
                  var embedPath = (apiJSON["src"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
            else { return nil }
            if embedPath.hasPrefix("/") { embedPath.removeFirst() }
            let embedURL = "\(baseURL)/\(embedPath)"
            let embedHTML = try await httpGet(
                url: embedURL,
                referer: "\(baseURL)/",
                origin: baseURL,
                accept: "text/html,application/xhtml+xml",
                xhr: true
            )
            let playlistBlock = scriptBlock(embedHTML, marker: "window.masterPlaylist")
            let videoId = pickScriptValue(embedHTML, objectName: "window.video", key: "id")
                ?? firstMatch(embedHTML, pattern: #"id:\s*['"](\d+)['"]"#)
            let token = pickKeyValue(playlistBlock, key: "token")
            let expires = pickKeyValue(playlistBlock, key: "expires")
            guard let videoId, let token, let expires else { return nil }

            var basePlaylist = parseActiveStreamURL(embedHTML)
                ?? pickUnquotedKey(playlistBlock, key: "url")
                ?? "\(baseURL)/playlist/\(videoId)"
            var extras: [(String, String)] = [
                ("token", token),
                ("expires", expires),
                ("lang", lang),
            ]
            if !basePlaylist.contains("b=1"),
               playlistBlock?.range(of: #"url:\s*['"][^'"]*b=1"#, options: .regularExpression) != nil {
                extras.append(("b", "1"))
            }
            if embedHTML.contains("window.canPlayFHD = true") {
                extras.append(("h", "1"))
            }
            let playlistURL = appendQuery(basePlaylist, extras)
            let playlist = try await httpGet(url: playlistURL, referer: embedURL, accept: "*/*")
            guard playlist.contains("#EXTM3U") else { return nil }
            let parsed = parseMasterPlaylist(playlist, baseURL: playlistURL)
            return Playlist(
                playlistURL: playlistURL,
                referer: embedURL,
                variants: parsed.variants,
                captions: parsed.captions,
                audioTracks: parsed.audioTracks
            )
        } catch {
            return nil
        }
    }

    static func parseMasterPlaylist(_ content: String, baseURL: String) -> Playlist {
        var variants: [Variant] = []
        var captions: [CaptionTrack] = []
        var audioTracks: [StreamAudioTrack] = []
        var pending: String?
        for raw in content.components(separatedBy: .newlines) {
            let line = raw.trimmingCharacters(in: .whitespaces)
            if line.hasPrefix("#EXT-X-STREAM-INF:") {
                pending = line
            } else if line.hasPrefix("#EXT-X-MEDIA:TYPE=AUDIO") {
                let name = attribute(line, "NAME") ?? ""
                let language = attribute(line, "LANGUAGE") ?? ""
                audioTracks.append(StreamAudioTrack(
                    language: language.isEmpty ? name : language,
                    languageName: name.isEmpty ? (language.isEmpty ? "Audio" : language) : name,
                    isDefault: line.contains("DEFAULT=YES"),
                    provider: VideoSource.vixsrc
                ))
            } else if line.hasPrefix("#EXT-X-MEDIA:TYPE=SUBTITLES") {
                guard let uri = attribute(line, "URI") else { continue }
                let name = attribute(line, "NAME") ?? ""
                let language = attribute(line, "LANGUAGE") ?? ""
                captions.append(CaptionTrack(
                    url: resolve(baseURL, uri),
                    language: language.isEmpty ? name : language,
                    languageName: name.isEmpty ? (language.isEmpty ? "Subtitle" : language) : name,
                    provider: VideoSource.vixsrc
                ))
            } else if !line.hasPrefix("#"), !line.isEmpty, let info = pending {
                let resolution = firstMatch(info, pattern: #"RESOLUTION=\d+x(\d+)"#)
                    ?? firstMatch(resolve(baseURL, line), pattern: #"rendition=(\d+)p"#)
                    ?? "0"
                let bandwidth = Int64(firstMatch(info, pattern: #"BANDWIDTH=(\d+)"#) ?? "0") ?? 0
                variants.append(Variant(url: resolve(baseURL, line), resolution: resolution, bandwidth: bandwidth))
                pending = nil
            }
        }
        let sorted = Dictionary(grouping: variants, by: \.resolution)
            .compactMap { $0.value.max(by: { $0.bandwidth < $1.bandwidth }) }
            .sorted { (Int($0.resolution) ?? 0) > (Int($1.resolution) ?? 0) }
        return Playlist(playlistURL: baseURL, referer: "", variants: sorted, captions: captions, audioTracks: audioTracks)
    }

    private static func httpGet(
        url: String,
        referer: String? = nil,
        origin: String? = nil,
        accept: String = "*/*",
        xhr: Bool = false
    ) async throws -> String {
        guard let resolved = URL(string: url) else { throw APIError.invalidURL }
        var request = URLRequest(url: resolved)
        request.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        request.setValue(accept, forHTTPHeaderField: "Accept")
        if let referer { request.setValue(referer, forHTTPHeaderField: "Referer") }
        if let origin { request.setValue(origin, forHTTPHeaderField: "Origin") }
        if xhr { request.setValue("XMLHttpRequest", forHTTPHeaderField: "X-Requested-With") }
        let (data, response) = try await URLSession.shared.data(for: request)
        let code = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(code) else { throw APIError.http(code, "") }
        return String(data: data, encoding: .utf8) ?? ""
    }

    private static func scriptBlock(_ html: String, marker: String) -> String? {
        guard let start = html.range(of: marker) else { return nil }
        let rest = html[start.lowerBound...]
        if let next = rest.dropFirst(marker.count).range(of: "window.") {
            return String(html[start.lowerBound..<next.lowerBound])
        }
        return String(rest)
    }

    private static func pickScriptValue(_ html: String, objectName: String, key: String) -> String? {
        pickKeyValue(scriptBlock(html, marker: objectName), key: key)
            ?? pickUnquotedKey(scriptBlock(html, marker: objectName), key: key)
    }

    private static func pickKeyValue(_ block: String?, key: String) -> String? {
        guard let block else { return nil }
        return firstMatch(block, pattern: #"[\'"]\#(key)[\'"]\s*:\s*[\'"]([^\'"]+)[\'"]"#)
    }

    private static func pickUnquotedKey(_ block: String?, key: String) -> String? {
        guard let block else { return nil }
        return firstMatch(block, pattern: #"\b\#(key)\s*:\s*[\'"]([^\'"]+)[\'"]"#)
    }

    private static func parseActiveStreamURL(_ html: String) -> String? {
        guard let raw = firstMatch(html, pattern: #"window\.streams\s*=\s*(\[[^\]]+\])"#) else { return nil }
        let cleaned = raw.replacingOccurrences(of: "\\/", with: "/")
        guard let data = cleaned.data(using: .utf8),
              let array = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]]
        else { return nil }
        if let active = array.first(where: { isActive($0["active"]) }),
           let url = active["url"] as? String, !url.isEmpty {
            return url
        }
        return array.first?["url"] as? String
    }

    private static func isActive(_ value: Any?) -> Bool {
        if let flag = value as? Bool { return flag }
        if let number = value as? NSNumber { return number.intValue == 1 }
        return false
    }

    private static func appendQuery(_ url: String, _ params: [(String, String)]) -> String {
        var result = url
        for (key, value) in params where !value.isEmpty {
            if result.range(of: "(?:^|[?&])\(NSRegularExpression.escapedPattern(for: key))=", options: .regularExpression) != nil {
                continue
            }
            let encoded = value.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? value
            result += result.contains("?") ? "&\(key)=\(encoded)" : "?\(key)=\(encoded)"
        }
        return result
    }

    private static func resolve(_ base: String, _ relative: String) -> String {
        if relative.hasPrefix("http") { return relative }
        return URL(string: relative, relativeTo: URL(string: base))?.absoluteString ?? relative
    }

    private static func attribute(_ line: String, _ name: String) -> String? {
        firstMatch(line, pattern: #"\#(name)="([^"]+)""#)
    }

    private static func firstMatch(_ text: String, pattern: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return nil }
        let range = NSRange(text.startIndex..., in: text)
        guard let match = regex.firstMatch(in: text, range: range), match.numberOfRanges > 1,
              let swiftRange = Range(match.range(at: 1), in: text)
        else { return nil }
        return String(text[swiftRange])
    }
}

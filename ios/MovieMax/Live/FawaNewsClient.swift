import Foundation

/// Direct FawaNews football / sports schedule + HLS stream resolver.
///
/// FawaNews lists today's events on its homepage. Each event page embeds one
/// or more HLS URLs as JavaScript string expressions. This client scrapes both
/// layers on-device so football streams no longer depend on the ScoreSwiss API
/// (or any backend).
actor FawaNewsClient {
    static let shared = FawaNewsClient()

    private static let baseURL = "http://www.fawanews.sc/"
    private static let referer = "http://www.fawanews.sc/"
    private static let origin = "http://www.fawanews.sc"
    private static let userAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private static let cacheTTL: TimeInterval = 30

    private struct HomeEvent {
        var href: String
        var title: String
        var league: String
        var time: String
        var thumbnail: String?
    }

    private var cachedMatches: [LiveMatch] = []
    private var cachedAt = Date.distantPast

    func fetchMatches() async -> [LiveMatch] {
        if !cachedMatches.isEmpty, Date().timeIntervalSince(cachedAt) < Self.cacheTTL {
            return cachedMatches
        }
        guard let homeHtml = await Self.fetchText(Self.baseURL) else { return [] }
        let events = Self.parseHomeEvents(homeHtml)
        guard !events.isEmpty else { return [] }

        let matches: [LiveMatch] = await withTaskGroup(of: (Int, LiveMatch?).self) { group in
            for (index, event) in events.enumerated() {
                group.addTask { (index, await Self.resolve(event)) }
            }
            var results: [(Int, LiveMatch?)] = []
            for await item in group { results.append(item) }
            return results.sorted { $0.0 < $1.0 }.compactMap { $0.1 }
        }

        if !matches.isEmpty {
            cachedMatches = matches
            cachedAt = Date()
        }
        return matches
    }

    // MARK: - Homepage parsing

    private static func parseHomeEvents(_ html: String) -> [HomeEvent] {
        let regex = try? NSRegularExpression(pattern: #"(?=<div class="user-item[ "])"#)
        let ns = html as NSString
        let fullRange = NSRange(location: 0, length: ns.length)
        let starts = regex?.matches(in: html, range: fullRange).map { $0.range.location } ?? []

        var events: [HomeEvent] = []
        var seen = Set<String>()
        for (index, start) in starts.enumerated() {
            let end = index + 1 < starts.count ? starts[index + 1] : ns.length
            let chunk = ns.substring(with: NSRange(location: start, length: end - start))
            guard chunk.contains("user-item__playing") else { continue }
            guard let href = captureGroups(#"<a href="([^"]+\.html)"#, in: chunk)?.first?
                    .trimmingCharacters(in: .whitespacesAndNewlines),
                  !href.isEmpty,
                  let rawName = captureGroups(#"user-item__name">([^<]+)"#, in: chunk)?.first?
                    .trimmingCharacters(in: .whitespacesAndNewlines),
                  !rawName.isEmpty,
                  seen.insert(href).inserted
            else { continue }

            let playing = captureGroups(#"user-item__playing">([^<]+)"#, in: chunk)?.first?
                .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let image = captureGroups(#"<img src="([^"]+)"#, in: chunk)?.first?
                .trimmingCharacters(in: .whitespacesAndNewlines)
            let (league, time) = splitLeagueAndTime(playing)
            events.append(
                HomeEvent(
                    href: href,
                    title: decodeHTML(rawName),
                    league: decodeHTML(league).isEmpty ? "Live Sports" : decodeHTML(league),
                    time: time,
                    thumbnail: image?.hasPrefix("http") == true ? image : nil
                )
            )
        }
        return events
    }

    private static func splitLeagueAndTime(_ playing: String) -> (String, String) {
        let text = playing.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let groups = captureGroups(#"^(.*?)\s+(\d{1,2}:\d{2})\s*$"#, in: text),
              groups.count >= 2 else {
            return (text, "")
        }
        return (groups[0].trimmingCharacters(in: .whitespacesAndNewlines), groups[1])
    }

    private static func resolve(_ event: HomeEvent) async -> LiveMatch? {
        var allowed = CharacterSet.urlPathAllowed
        allowed.remove(charactersIn: "?#")
        let encoded = event.href.addingPercentEncoding(withAllowedCharacters: allowed) ?? event.href
        guard let html = await fetchText(baseURL + encoded) else { return nil }
        guard let streamURL = extractStreamURLs(html).first else { return nil }
        return LiveMatch(
            id: stableID(event.href),
            name: event.title,
            time: event.time.isEmpty ? "Live" : event.time,
            startTime: event.time,
            league: event.league,
            logo: event.thumbnail ?? "",
            link: streamURL,
            referrer: referer,
            origin: origin,
            userAgent: userAgent,
            cookie: ""
        )
    }

    private static func stableID(_ href: String) -> String {
        // FNV-1a keeps ids stable across refreshes within the app.
        var hash: UInt64 = 14_695_981_039_346_656_037
        for byte in href.utf8 {
            hash ^= UInt64(byte)
            hash = hash &* 1_099_511_628_211
        }
        return "fawa-" + String(hash, radix: 16)
    }

    // MARK: - Match page stream extraction

    /// Evaluates the small JavaScript variable block around `new Clappr.Player`.
    /// Handles both shapes used by FawaNews:
    ///   var d1 = "..."; var d2 = "..."; var d3 = "..."; var VVVV = [d1 + d2 + d3];
    ///   var S1 = ["...", "..."]; var S2 = "..."; var S3 = "..."; var looo = [];
    ///   for (var i = 0; i < S1.length; i++) { looo.push(S1[i] + S2 + S3); }
    private static func extractStreamURLs(_ html: String) -> [String] {
        guard let playerRange = html.range(of: "id=\"player\""),
              let clapprRange = html.range(of: "new Clappr.Player", range: playerRange.upperBound..<html.endIndex)
        else { return [] }
        let scriptEnd = html.range(of: "</script>", range: clapprRange.upperBound..<html.endIndex)?.lowerBound
            ?? html.endIndex
        let script = String(html[playerRange.lowerBound..<scriptEnd])
        let ns = script as NSString
        let fullRange = NSRange(location: 0, length: ns.length)

        var variables: [String: Any] = [:]
        let declaration = try? NSRegularExpression(pattern: #"var\s+([A-Za-z_$][\w$]*)\s*=\s*([^;]+);"#)
        declaration?.enumerateMatches(in: script, range: fullRange) { match, _, _ in
            guard let match else { return }
            let name = ns.substring(with: match.range(at: 1))
            let rhs = ns.substring(with: match.range(at: 2)).trimmingCharacters(in: .whitespacesAndNewlines)
            if rhs.hasPrefix("[") {
                var values: [String] = []
                if let close = rhs.lastIndex(of: "]"), close > rhs.startIndex {
                    let inner = String(rhs[rhs.index(after: rhs.startIndex)..<close])
                        .trimmingCharacters(in: .whitespacesAndNewlines)
                    if !inner.isEmpty {
                        for expression in splitTopLevel(inner, delimiter: ",") {
                            if let value = evalExpression(expression, variables: variables, indices: [:]) {
                                values.append(value)
                            }
                        }
                    }
                }
                variables[name] = values
            } else if let value = evalExpression(rhs, variables: variables, indices: [:]) {
                variables[name] = value
            }
        }

        let loopPattern = #"for\s*\(\s*var\s+([A-Za-z_$][\w$]*)\s*=\s*0\s*;\s*\1\s*<\s*([A-Za-z_$][\w$]*)\.length\s*;\s*\1\+\+\s*\)\s*\{([^}]*)\}"#
        let pushPattern = #"([A-Za-z_$][\w$]*)\.push\(([^)]+)\)"#
        if let loopRegex = try? NSRegularExpression(pattern: loopPattern),
           let pushRegex = try? NSRegularExpression(pattern: pushPattern) {
            for loop in loopRegex.matches(in: script, range: fullRange) {
                let indexName = ns.substring(with: loop.range(at: 1))
                let arrayName = ns.substring(with: loop.range(at: 2))
                let body = ns.substring(with: loop.range(at: 3))
                guard let array = variables[arrayName] as? [String] else { continue }
                let bodyNS = body as NSString
                guard let push = pushRegex.firstMatch(in: body, range: NSRange(location: 0, length: bodyNS.length))
                else { continue }
                let targetName = bodyNS.substring(with: push.range(at: 1))
                let expression = bodyNS.substring(with: push.range(at: 2))
                var target = (variables[targetName] as? [String]) ?? []
                for index in array.indices {
                    if let value = evalExpression(expression, variables: variables, indices: [indexName: index]) {
                        target.append(value)
                    }
                }
                variables[targetName] = target
            }
        }

        let sourceName = captureGroups(#"source\s*:\s*([A-Za-z_$][\w$]*)\s*\["#, in: script)?.first
        let rawList: [String]
        if let sourceName, let list = variables[sourceName] as? [String] {
            rawList = list
        } else {
            rawList = variables.values.reversed().compactMap { $0 as? [String] }.first ?? []
        }
        return rawList.filter { url in
            let lower = url.lowercased()
            return lower.hasPrefix("http") && lower.contains("m3u")
        }
    }

    private static func evalExpression(
        _ expression: String,
        variables: [String: Any],
        indices: [String: Int]
    ) -> String? {
        let parts = splitTopLevel(expression.trimmingCharacters(in: .whitespacesAndNewlines), delimiter: "+")
        var output = ""
        for raw in parts {
            let token = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            if token.isEmpty { continue }
            if token.count >= 2,
               let first = token.first, let last = token.last,
               (first == "\"" && last == "\"") || (first == "'" && last == "'") {
                output += unescapeJS(String(token.dropFirst().dropLast()))
                continue
            }
            if let indexed = captureGroups(#"^([A-Za-z_$][\w$]*)\[([^\]]+)]$"#, in: token),
               indexed.count >= 2 {
                let arrayName = indexed[0]
                let indexToken = indexed[1].trimmingCharacters(in: .whitespacesAndNewlines)
                guard let array = variables[arrayName] as? [String] else { return nil }
                let index = indices[indexToken] ?? Int(indexToken)
                guard let index, array.indices.contains(index) else { return nil }
                output += array[index]
                continue
            }
            if let value = variables[token] as? String {
                output += value
                continue
            }
            if Int64(token) != nil {
                output += token
                continue
            }
            return nil
        }
        return output
    }

    private static func splitTopLevel(_ input: String, delimiter: Character) -> [String] {
        var parts: [String] = []
        var current = ""
        var quote: Character?
        var escaped = false
        for char in input {
            if escaped {
                current.append(char)
                escaped = false
                continue
            }
            if let activeQuote = quote {
                current.append(char)
                if char == "\\" {
                    escaped = true
                } else if char == activeQuote {
                    quote = nil
                }
                continue
            }
            if char == "\"" || char == "'" {
                quote = char
                current.append(char)
            } else if char == delimiter {
                parts.append(current)
                current = ""
            } else {
                current.append(char)
            }
        }
        parts.append(current)
        return parts
    }

    private static func unescapeJS(_ value: String) -> String {
        value
            .replacingOccurrences(of: "\\/", with: "/")
            .replacingOccurrences(of: "\\\"", with: "\"")
            .replacingOccurrences(of: "\\'", with: "'")
            .replacingOccurrences(of: "\\\\", with: "\\")
    }

    // MARK: - Helpers

    private static func captureGroups(_ pattern: String, in text: String) -> [String]? {
        guard let regex = try? NSRegularExpression(pattern: pattern, options: [.dotMatchesLineSeparators]) else {
            return nil
        }
        let ns = text as NSString
        guard let match = regex.firstMatch(in: text, range: NSRange(location: 0, length: ns.length)),
              match.numberOfRanges > 1 else { return nil }
        return (1..<match.numberOfRanges).map { ns.substring(with: match.range(at: $0)) }
    }

    private static func decodeHTML(_ value: String) -> String {
        var text = value
        let named = [
            "&amp;": "&", "&quot;": "\"", "&#39;": "'", "&apos;": "'",
            "&lt;": "<", "&gt;": ">", "&nbsp;": " ",
        ]
        for (entity, replacement) in named {
            text = text.replacingOccurrences(of: entity, with: replacement)
        }
        guard let regex = try? NSRegularExpression(pattern: #"&#(x?[0-9A-Fa-f]+);"#) else {
            return text.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        let ns = text as NSString
        let matches = regex.matches(in: text, range: NSRange(location: 0, length: ns.length))
        let mutable = NSMutableString(string: text)
        for match in matches.reversed() {
            let token = ns.substring(with: match.range(at: 1))
            let scalarValue: UInt32?
            if token.lowercased().hasPrefix("x") {
                scalarValue = UInt32(token.dropFirst(), radix: 16)
            } else {
                scalarValue = UInt32(token)
            }
            if let scalarValue, let scalar = UnicodeScalar(scalarValue) {
                mutable.replaceCharacters(in: match.range, with: String(scalar))
            }
        }
        return (mutable as String).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    // MARK: - HTTP

    private static func fetchText(_ urlString: String) async -> String? {
        guard let url = URL(string: urlString) else { return nil }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 15)
        request.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        request.setValue(
            "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            forHTTPHeaderField: "Accept"
        )
        request.setValue("en-US,en;q=0.9", forHTTPHeaderField: "Accept-Language")
        request.setValue(referer, forHTTPHeaderField: "Referer")
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
                return nil
            }
            // FawaNews pages contain a few non-UTF-8 bytes; decode leniently.
            return String(decoding: data, as: UTF8.self)
        } catch {
            return nil
        }
    }
}

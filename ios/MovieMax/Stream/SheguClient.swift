import CryptoKit
import Foundation
import JavaScriptCore

/// Cinejoy / Shegu (`api.shegu.st`) stream resolver.
/// Seals requests with bundled `crush.wasm` (same as the website), decrypts AES-GCM responses.
enum SheguClient {
    static let apiBase = "https://api.shegu.st"
    static let siteOrigin = "https://cinejoy.to"
    static let userAgent = AppConfig.iosUserAgent

    struct Playlist {
        var playlistURL: String
        var referer: String
        var server: String
        var variants: [Variant]
        var captions: [CaptionTrack]
    }

    struct Variant {
        var url: String
        var resolution: String
        var bandwidth: Int64
    }

    static func fetchPlaylist(tmdbId: Int, tv: Bool, season: Int, episode: Int) async -> Playlist? {
        guard tmdbId > 0 else { return nil }
        do {
            async let serversTask = fetchServerNames()
            async let captionsTask = fetchCaptions(tmdbId: tmdbId, tv: tv, season: season, episode: episode)
            let servers = await serversTask
            let captions = await captionsTask
            guard !servers.isEmpty else { return nil }

            // Site uses `series` for TV paths (verified against live API).
            let pathAction = tv ? "series" : "movie"

            var payload: [String: String] = ["tmdb": "\(tmdbId)"]
            if tv {
                payload["season"] = "\(max(season, 1))"
                payload["episode"] = "\(max(episode, 1))"
            }

            // Probe preferred mirrors first; fall through the rest.
            let ordered = preferServers(servers)
            let found = await withTaskGroup(of: Playlist?.self, returning: Playlist?.self) { group in
                var remaining = ordered
                let parallel = min(4, remaining.count)
                for _ in 0..<parallel {
                    guard let name = remaining.first else { break }
                    remaining.removeFirst()
                    group.addTask {
                        await resolveServer(name: name, pathAction: pathAction, payload: payload, captions: captions)
                    }
                }
                while let result = await group.next() {
                    if let result { group.cancelAll(); return result }
                    if let name = remaining.first {
                        remaining.removeFirst()
                        group.addTask {
                            await resolveServer(name: name, pathAction: pathAction, payload: payload, captions: captions)
                        }
                    }
                }
                return nil
            }
            return found
        } catch {
            return nil
        }
    }

    static func playbackHeaders(referer: String = siteOrigin + "/") -> [String: String] {
        [
            "User-Agent": userAgent,
            "Referer": referer,
            "Origin": siteOrigin,
            "Accept": "*/*",
        ]
    }

    // MARK: - Resolve

    private static func resolveServer(
        name: String,
        pathAction: String,
        payload: [String: String],
        captions: [CaptionTrack]
    ) async -> Playlist? {
        let path = "/\(name)/\(pathAction)"
        guard let json = try? await sealedPOST(path: path, payload: payload),
              let status = json["status"] as? Int, status == 200,
              let data = json["data"] as? [String: Any],
              let streams = data["stream"] as? [[String: Any]]
        else { return nil }

        for stream in streams {
            let type = (stream["type"] as? String)?.lowercased() ?? ""
            if type == "hls", let playlist = stream["playlist"] as? String, playlist.hasPrefix("http") {
                let headers = playbackHeaders()
                var variants: [Variant] = []
                if let body = try? await httpGet(url: playlist, headers: headers), body.contains("#EXTM3U") {
                    let parsed = VixSrcClient.parseMasterPlaylist(body, baseURL: playlist)
                    variants = parsed.variants.map {
                        Variant(url: $0.url, resolution: $0.resolution, bandwidth: $0.bandwidth)
                    }
                }
                let streamCaptions = parseInlineCaptions(stream["captions"]) + captions
                return Playlist(
                    playlistURL: playlist,
                    referer: siteOrigin + "/",
                    server: name,
                    variants: variants,
                    captions: dedupeCaptions(streamCaptions)
                )
            }
            if type == "file", let qualities = stream["qualities"] as? [String: Any] {
                // Relative Canaias tokens need a second hop; skip unless absolute.
                for (res, value) in qualities {
                    guard let map = value as? [String: Any],
                          let url = map["url"] as? String,
                          url.hasPrefix("http")
                    else { continue }
                    let isHLS = VideoSource.looksLikeHLS(url) || (map["type"] as? String)?.lowercased() == "hls"
                    if isHLS {
                        return Playlist(
                            playlistURL: url,
                            referer: siteOrigin + "/",
                            server: name,
                            variants: [Variant(url: url, resolution: res.filter(\.isNumber).isEmpty ? "auto" : res.filter(\.isNumber), bandwidth: 0)],
                            captions: captions
                        )
                    }
                }
            }
        }
        return nil
    }

    private static func preferServers(_ names: [String]) -> [String] {
        let preferred = ["Lisbon", "Nebula", "Solara", "Athens", "Joy", "Castle", "Sakura", "Canaias"]
        var seen = Set<String>()
        var out: [String] = []
        for name in preferred where names.contains(name) {
            out.append(name)
            seen.insert(name)
        }
        for name in names where !seen.contains(name) {
            out.append(name)
        }
        return out
    }

    private static func fetchServerNames() async -> [String] {
        guard let data = try? await httpData(url: "\(apiBase)/servers"),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let servers = root["servers"] as? [[String: Any]]
        else {
            return ["Lisbon", "Nebula", "Solara"]
        }
        return servers.compactMap { item in
            guard (item["status"] as? String) == "ok",
                  let name = item["name"] as? String, !name.isEmpty
            else { return nil }
            return name
        }
    }

    private static func fetchCaptions(tmdbId: Int, tv: Bool, season: Int, episode: Int) async -> [CaptionTrack] {
        var url = "https://subtitles.shegu.st/subtitles?type=\(tv ? "tv" : "movie")&tmdb=\(tmdbId)"
        if tv {
            url += "&season=\(max(season, 1))&episode=\(max(episode, 1))"
        }
        guard let data = try? await httpData(url: url),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let items = root["subtitles"] as? [[String: Any]]
        else { return [] }
        // Prefer a small English-first set so the picker stays usable.
        let mapped: [CaptionTrack] = items.compactMap { item in
            guard let url = item["url"] as? String, !url.isEmpty else { return nil }
            let language = (item["language"] as? String) ?? ""
            let display = (item["display"] as? String) ?? language
            return CaptionTrack(
                url: url,
                language: language,
                languageName: Self.prettyCaptionName(language: language, display: display),
                provider: VideoSource.shegu
            )
        }
        let english = mapped.filter { $0.language.lowercased().hasPrefix("en") }
        if english.count >= 3 { return Array(english.prefix(8)) }
        return Array((english + mapped.filter { !$0.language.lowercased().hasPrefix("en") }).prefix(12))
    }

    private static func parseInlineCaptions(_ raw: Any?) -> [CaptionTrack] {
        guard let items = raw as? [[String: Any]] else { return [] }
        return items.compactMap { item in
            guard let url = item["url"] as? String ?? item["file"] as? String, url.hasPrefix("http") else { return nil }
            let language = (item["language"] as? String) ?? (item["lang"] as? String) ?? ""
            let name = (item["label"] as? String) ?? (item["display"] as? String) ?? language
            return CaptionTrack(url: url, language: language, languageName: name.isEmpty ? "Subtitle" : name, provider: VideoSource.shegu)
        }
    }

    private static func dedupeCaptions(_ captions: [CaptionTrack]) -> [CaptionTrack] {
        var seen = Set<String>()
        return captions.filter { seen.insert($0.url).inserted }
    }

    /// Prefer real language names over Shegu's "English (24667)" download-count labels.
    private static func prettyCaptionName(language: String, display: String) -> String {
        let lang = language.trimmingCharacters(in: .whitespacesAndNewlines)
        if !lang.isEmpty,
           let name = Locale.current.localizedString(forLanguageCode: lang) ?? Locale(identifier: "en").localizedString(forLanguageCode: lang),
           !name.isEmpty {
            return name
        }
        let raw = display.trimmingCharacters(in: .whitespacesAndNewlines)
        if raw.isEmpty { return "Subtitle" }
        // Strip trailing " (12345)" counters from opensubs-style labels.
        if let cleaned = raw.range(of: #"\s*\(\d+\)\s*$"#, options: .regularExpression) {
            let base = raw[..<cleaned.lowerBound].trimmingCharacters(in: .whitespacesAndNewlines)
            if !base.isEmpty { return String(base) }
        }
        return raw
    }

    // MARK: - Sealed API

    private static func sealedPOST(path: String, payload: [String: String]) async throws -> [String: Any] {
        let sealed = try await SheguSealer.shared.seal(path: path, payload: payload)
        guard let url = URL(string: "\(apiBase)/g") else { throw APIError.invalidURL }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.httpBody = sealed.body
        request.setValue("text/plain;charset=UTF-8", forHTTPHeaderField: "Content-Type")
        request.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        request.setValue(siteOrigin, forHTTPHeaderField: "Origin")
        request.setValue(siteOrigin + "/", forHTTPHeaderField: "Referer")
        request.setValue("application/octet-stream", forHTTPHeaderField: "Accept")
        let (data, response) = try await URLSession.shared.data(for: request)
        let code = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(code) else { throw APIError.http(code, "") }
        let plain = try SheguSealer.decrypt(response: data, sealed: sealed)
        guard let json = try JSONSerialization.jsonObject(with: plain) as? [String: Any] else {
            throw APIError.decoding
        }
        return json
    }

    private static func httpData(url: String) async throws -> Data {
        guard let resolved = URL(string: url) else { throw APIError.invalidURL }
        var request = URLRequest(url: resolved)
        request.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        request.setValue(siteOrigin + "/", forHTTPHeaderField: "Referer")
        request.setValue(siteOrigin, forHTTPHeaderField: "Origin")
        let (data, response) = try await URLSession.shared.data(for: request)
        let code = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(code) else { throw APIError.http(code, "") }
        return data
    }

    private static func httpGet(url: String, headers: [String: String]) async throws -> String {
        guard let resolved = URL(string: url) else { throw APIError.invalidURL }
        var request = URLRequest(url: resolved)
        for (key, value) in headers {
            request.setValue(value, forHTTPHeaderField: key)
        }
        let (data, response) = try await URLSession.shared.data(for: request)
        let code = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(code) else { throw APIError.http(code, "") }
        return String(data: data, encoding: .utf8) ?? ""
    }
}

// MARK: - WASM seal + AES-GCM decrypt

private struct SheguSealed {
    var responseKey: Data
    var keyId: UInt8
    var ephemeralPublic: Data
    var body: Data
}

private final class SheguSealer: @unchecked Sendable {
    static let shared = SheguSealer()

    private static let headerSize = 98 // 32 responseKey + 1 keyId + 65 ephemeralPublic
    private static let aadPrefix = Data("lumen-gate-v2".utf8)
    private static let randomSize = 44
    private static let overhead = 512

    private let queue = DispatchQueue(label: "com.omk.moviemax.shegu.seal")
    private var context: JSContext?
    private var ready = false

    func seal(path: String, payload: [String: String]) async throws -> SheguSealed {
        try await withCheckedThrowingContinuation { cont in
            queue.async {
                do {
                    try self.ensureReady()
                    let sealed = try self.sealSync(path: path, payload: payload)
                    cont.resume(returning: sealed)
                } catch {
                    cont.resume(throwing: error)
                }
            }
        }
    }

    static func decrypt(response: Data, sealed: SheguSealed) throws -> Data {
        guard response.count > 12 + 16 else { throw APIError.decoding }
        let iv = response.prefix(12)
        let ciphertext = response.suffix(from: 12)
        var aad = Data()
        aad.append(aadPrefix)
        aad.append(contentsOf: [0, 2, sealed.keyId])
        aad.append(sealed.ephemeralPublic)
        let key = SymmetricKey(data: sealed.responseKey)
        let box = try AES.GCM.SealedBox(nonce: AES.GCM.Nonce(data: iv), ciphertext: ciphertext.dropLast(16), tag: ciphertext.suffix(16))
        return try AES.GCM.open(box, using: key, authenticating: aad)
    }

    private func ensureReady() throws {
        if ready { return }
        guard let wasm = loadWasm() else { throw APIError.decoding }
        let ctx = JSContext()!
        ctx.exceptionHandler = { _, exc in
            NSLog("Shegu JS: %@", exc?.toString() ?? "")
        }
        ctx.evaluateScript(Self.bootstrapJS)
        ctx.setObject(wasm.base64EncodedString(), forKeyedSubscript: "wasmB64" as NSString)

        let lock = NSCondition()
        var done = false
        var failed: String?
        let onDone: @convention(block) (JSValue?) -> Void = { _ in
            lock.lock()
            done = true
            lock.broadcast()
            lock.unlock()
        }
        let onFail: @convention(block) (JSValue?) -> Void = { err in
            lock.lock()
            failed = err?.toString()
            done = true
            lock.broadcast()
            lock.unlock()
        }
        ctx.setObject(onDone, forKeyedSubscript: "__onReady" as NSString)
        ctx.setObject(onFail, forKeyedSubscript: "__onFail" as NSString)
        ctx.evaluateScript("""
        WebAssembly.instantiate(u8FromB64(wasmB64).buffer, {}).then(function(mod) {
          __shegu = mod.instance.exports;
          __onReady(1);
        }, __onFail);
        """)

        // Pump the runloop so the instantiate promise settles on this thread.
        let deadline = Date().addingTimeInterval(8)
        lock.lock()
        while !done {
            lock.unlock()
            RunLoop.current.run(mode: .default, before: Date().addingTimeInterval(0.05))
            lock.lock()
            if Date() > deadline { break }
        }
        lock.unlock()
        if let failed { throw APIError.http(0, failed) }
        guard done, ctx.objectForKeyedSubscript("__shegu").isObject else {
            throw APIError.decoding
        }
        context = ctx
        ready = true
    }

    private func sealSync(path: String, payload: [String: String]) throws -> SheguSealed {
        guard let ctx = context else { throw APIError.decoding }
        let envelope: [String: Any] = ["path": path, "payload": payload]
        let jsonData = try JSONSerialization.data(withJSONObject: envelope, options: [])
        guard let json = String(data: jsonData, encoding: .utf8) else { throw APIError.decoding }

        ctx.setObject(json, forKeyedSubscript: "__json" as NSString)
        let result = ctx.evaluateScript("sealRequest(__json)")
        if let exc = ctx.exception {
            throw APIError.http(0, exc.toString() ?? "seal failed")
        }
        guard let dict = result?.toDictionary(),
              let hdr = dict["hdr"] as? [Any],
              let bodyNums = dict["body"] as? [Any],
              hdr.count >= Self.headerSize
        else { throw APIError.decoding }

        let header = Data(hdr.prefix(Self.headerSize).map { UInt8(truncating: ($0 as? NSNumber) ?? 0) })
        let body = Data(bodyNums.map { UInt8(truncating: ($0 as? NSNumber) ?? 0) })
        return SheguSealed(
            responseKey: header.prefix(32),
            keyId: header[32],
            ephemeralPublic: header.subdata(in: 33..<98),
            body: body
        )
    }

    private func loadWasm() -> Data? {
        if let url = Bundle.main.url(forResource: "crush", withExtension: "wasm"),
           let data = try? Data(contentsOf: url) {
            return data
        }
        // Dev / missing-resource fallback: pull from API once.
        let cache = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?
            .appendingPathComponent("crush.wasm")
        if let cache, let data = try? Data(contentsOf: cache), !data.isEmpty {
            return data
        }
        guard let url = URL(string: "\(SheguClient.apiBase)/crush.wasm"),
              let data = try? Data(contentsOf: url), !data.isEmpty
        else { return nil }
        if let cache { try? data.write(to: cache) }
        return data
    }

    private static let bootstrapJS = """
    function atob(input) {
      var chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=';
      var str = String(input).replace(/=+$/, '');
      var output = '';
      for (var bc = 0, bs, buffer, idx = 0;
           buffer = str.charAt(idx++);
           ~buffer && (bs = bc % 4 ? bs * 64 + buffer : buffer, bc++ % 4)
             ? output += String.fromCharCode(255 & bs >> (-2 * bc & 6)) : 0) {
        buffer = chars.indexOf(buffer);
      }
      return output;
    }
    function u8FromB64(b64) {
      var binary = atob(b64);
      var bytes = new Uint8Array(binary.length);
      for (var i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
      return bytes;
    }
    function utf8Encode(s) {
      if (typeof TextEncoder !== 'undefined') return new TextEncoder().encode(s);
      var out = [];
      for (var i = 0; i < s.length; i++) {
        var c = s.charCodeAt(i);
        if (c < 0x80) out.push(c);
        else if (c < 0x800) out.push(0xc0 | (c >> 6), 0x80 | (c & 0x3f));
        else out.push(0xe0 | (c >> 12), 0x80 | ((c >> 6) & 0x3f), 0x80 | (c & 0x3f));
      }
      return Uint8Array.from(out);
    }
    var __shegu = null;
    function sealRequest(jsonStr) {
      var exp = __shegu;
      if (!exp) throw new Error('wasm not ready');
      var json = utf8Encode(jsonStr);
      var rand = new Uint8Array(44);
      for (var i = 0; i < 44; i++) rand[i] = Math.floor(Math.random() * 256);
      var outCap = json.length + 512;
      var t = exp.alloc(json.length);
      var m = exp.alloc(rand.length);
      var r = exp.alloc(outCap);
      new Uint8Array(exp.memory.buffer).set(json, t);
      new Uint8Array(exp.memory.buffer).set(rand, m);
      var C = exp.seal_request(t, json.length, m, rand.length, r, outCap);
      if (C <= 98 || C > outCap) throw new Error('seal_request failed: ' + C);
      var sealed = new Uint8Array(exp.memory.buffer.slice(r, r + C));
      var hdr = [];
      for (var i = 0; i < 98; i++) hdr.push(sealed[i]);
      var body = [];
      for (var i = 98; i < sealed.length; i++) body.push(sealed[i]);
      try { exp.dealloc(t, json.length); } catch (e) {}
      try { exp.dealloc(m, rand.length); } catch (e) {}
      try { exp.dealloc(r, outCap); } catch (e) {}
      return { hdr: hdr, body: body };
    }
    """
}

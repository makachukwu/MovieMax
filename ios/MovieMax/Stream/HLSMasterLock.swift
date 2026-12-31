import Foundation

/// Builds a one-variant HLS master that keeps `#EXT-X-MEDIA` audio/subtitle groups.
/// Playing a CJ/Lisbon media playlist directly drops demuxed audio (silent video).
enum HLSMasterLock {
    /// Returns a local `file://` master containing only `variantURL` plus all MEDIA tags.
    static func lockedFileURL(
        masterPlaylist: String,
        masterURL: String,
        variantURL: String
    ) -> URL? {
        let locked = filter(masterPlaylist: masterPlaylist, masterURL: masterURL, variantURL: variantURL)
        guard locked.contains("#EXT-X-STREAM-INF:") else { return nil }

        let dir = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?
            .appendingPathComponent("hls-lock", isDirectory: true)
        guard let dir else { return nil }
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)

        let digest = StableHash.hex(variantURL)
        let file = dir.appendingPathComponent("\(digest).m3u8")
        do {
            try locked.data(using: .utf8)?.write(to: file, options: .atomic)
            return file
        } catch {
            return nil
        }
    }

    static func filter(masterPlaylist: String, masterURL: String, variantURL: String) -> String {
        let target = normalize(variantURL)
        var linesOut: [String] = ["#EXTM3U"]
        var pendingInf: String?
        var keptVariant = false

        for raw in masterPlaylist.components(separatedBy: .newlines) {
            let line = raw.trimmingCharacters(in: .whitespaces)
            if line.isEmpty { continue }

            if line.hasPrefix("#EXT-X-STREAM-INF:") {
                pendingInf = line
                continue
            }

            if let inf = pendingInf {
                pendingInf = nil
                if line.hasPrefix("#") { continue }
                let absolute = absoluteURL(line, relativeTo: masterURL)
                if normalize(absolute) == target || normalize(line) == target {
                    linesOut.append(inf)
                    linesOut.append(absolute)
                    keptVariant = true
                }
                continue
            }

            // Keep media groups (audio/subs) and playlist headers; drop other stream rows.
            if line.hasPrefix("#EXT-X-MEDIA:")
                || line.hasPrefix("#EXT-X-VERSION:")
                || line.hasPrefix("#EXT-X-INDEPENDENT-SEGMENTS")
                || line.hasPrefix("#EXT-X-START:")
                || line == "#EXTM3U" {
                if line != "#EXTM3U" { linesOut.append(line) }
            }
        }

        if !keptVariant {
            // Fallback: keep original playlist so playback still works.
            return masterPlaylist
        }
        return linesOut.joined(separator: "\n") + "\n"
    }

    private static func absoluteURL(_ maybeRelative: String, relativeTo masterURL: String) -> String {
        if maybeRelative.hasPrefix("http://") || maybeRelative.hasPrefix("https://") {
            return maybeRelative
        }
        return URL(string: maybeRelative, relativeTo: URL(string: masterURL))?.absoluteString ?? maybeRelative
    }

    private static func normalize(_ url: String) -> String {
        url.trimmingCharacters(in: .whitespacesAndNewlines)
    }
}

private enum StableHash {
    static func hex(_ text: String) -> String {
        var hash: UInt64 = 5381
        for byte in text.utf8 {
            hash = ((hash << 5) &+ hash) &+ UInt64(byte)
        }
        return String(hash, radix: 16)
    }
}

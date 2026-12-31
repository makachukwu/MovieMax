import Foundation

/// Matches MovieMaxAndroid `CdnPlaybackHeaders` — MovieBox CDN needs Accept/Origin/Referer.
enum CdnPlaybackHeaders {
    static func normalize(
        _ headers: [String: String]?,
        remoteOrigin: String? = nil,
        remoteReferer: String? = nil
    ) -> [String: String] {
        var normalized: [String: String] = [:]
        headers?.forEach { key, value in
            let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty { normalized[key] = trimmed }
        }
        if normalized.keys.first(where: { $0.caseInsensitiveCompare("Accept") == .orderedSame }) == nil {
            normalized["Accept"] = "*/*"
        }
        if normalized.keys.first(where: { $0.caseInsensitiveCompare("User-Agent") == .orderedSame }) == nil {
            normalized["User-Agent"] = AppConfig.iosUserAgent
        }

        let origin = firstNonEmpty(remoteOrigin) ?? headerValue(normalized, "Origin")
        let referer = firstNonEmpty(remoteReferer) ?? headerValue(normalized, "Referer")
        removeHeader(&normalized, "Origin")
        removeHeader(&normalized, "Referer")
        if let origin { normalized["Origin"] = ensureOrigin(origin) }
        if let referer { normalized["Referer"] = ensureReferer(referer) }
        return normalized
    }

    private static func firstNonEmpty(_ value: String?) -> String? {
        let trimmed = value?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return trimmed.isEmpty ? nil : trimmed
    }

    private static func headerValue(_ headers: [String: String], _ name: String) -> String? {
        headers.first { $0.key.caseInsensitiveCompare(name) == .orderedSame }?
            .value
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .nilIfEmpty
    }

    private static func removeHeader(_ headers: inout [String: String], _ name: String) {
        if let key = headers.keys.first(where: { $0.caseInsensitiveCompare(name) == .orderedSame }) {
            headers.removeValue(forKey: key)
        }
    }

    private static func ensureOrigin(_ value: String) -> String {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        if trimmed.lowercased().hasPrefix("http://") || trimmed.lowercased().hasPrefix("https://") {
            return trimmed
        }
        return "https://\(trimmed)"
    }

    private static func ensureReferer(_ value: String) -> String {
        let withScheme: String
        if value.lowercased().hasPrefix("http://") || value.lowercased().hasPrefix("https://") {
            withScheme = value.trimmingCharacters(in: .whitespacesAndNewlines)
        } else {
            withScheme = "https://\(value.trimmingCharacters(in: .whitespacesAndNewlines))"
        }
        return withScheme.hasSuffix("/") ? withScheme : "\(withScheme)/"
    }
}

private extension String {
    var nilIfEmpty: String? { isEmpty ? nil : self }
}

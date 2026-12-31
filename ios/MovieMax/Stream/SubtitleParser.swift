import Foundation

struct SubtitleCue: Hashable {
    var start: Double
    var end: Double
    var text: String
}

struct SubtitleEdges: Hashable {
    var firstSeconds: Double
    var lastSeconds: Double
}

enum SubtitleParser {
    static func parse(_ raw: String) -> [SubtitleCue] {
        // OpenSubtitles / Shegu often ship CRLF SRT. Normalize before block splits.
        let trimmed = raw
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return [] }

        // Old heuristic treated any SRT with "." in dialogue as WebVTT, then failed to
        // split CRLF blocks and collapsed the whole file into one ~1s cue.
        if trimmed.lowercased().hasPrefix("webvtt") {
            let vtt = parseVTT(trimmed)
            if !vtt.isEmpty { return vtt }
        }
        let srt = parseSRT(trimmed)
        if !srt.isEmpty { return srt }
        return parseVTT(trimmed)
    }

    /// First / last dialogue times from parsed cues (for Skip Intro / Play Next).
    static func edges(from cues: [SubtitleCue]) -> SubtitleEdges? {
        guard cues.count >= 2,
              let first = cues.first,
              let last = cues.last
        else { return nil }
        return SubtitleEdges(firstSeconds: first.start, lastSeconds: last.end)
    }

    static func edges(fromText raw: String) -> SubtitleEdges? {
        edges(from: parse(raw))
    }

    private static func parseVTT(_ text: String) -> [SubtitleCue] {
        var cues: [SubtitleCue] = []
        let blocks = text.components(separatedBy: "\n\n")
        for block in blocks {
            let lines = block.components(separatedBy: .newlines)
                .map { $0.trimmingCharacters(in: .whitespaces) }
                .filter { !$0.isEmpty && !$0.hasPrefix("WEBVTT") && !$0.hasPrefix("NOTE") && !$0.hasPrefix("STYLE") }
            guard let timingIndex = lines.firstIndex(where: { $0.contains("-->") }) else { continue }
            let timing = lines[timingIndex]
            let parts = timing.components(separatedBy: "-->")
            guard parts.count >= 2,
                  let start = parseTimestamp(parts[0]),
                  let end = parseTimestamp(parts[1].split(separator: " ").first.map(String.init) ?? parts[1])
            else { continue }
            // Stop cue body at the next timing line if a malformed block glues cues together.
            let bodyLines = lines.suffix(from: timingIndex + 1).prefix(while: { !$0.contains("-->") })
            let cleaned = stripTags(bodyLines.joined(separator: "\n"))
            if !cleaned.isEmpty {
                cues.append(SubtitleCue(start: start, end: end, text: cleaned))
            }
        }
        return cues
    }

    private static func parseSRT(_ text: String) -> [SubtitleCue] {
        var cues: [SubtitleCue] = []
        let blocks = text.components(separatedBy: "\n\n")
        for block in blocks {
            let lines = block.components(separatedBy: .newlines)
                .map { $0.trimmingCharacters(in: .whitespaces) }
                .filter { !$0.isEmpty }
            guard let timingIndex = lines.firstIndex(where: { $0.contains("-->") }) else { continue }
            let timing = lines[timingIndex].replacingOccurrences(of: ",", with: ".")
            let parts = timing.components(separatedBy: "-->")
            guard parts.count >= 2,
                  let start = parseTimestamp(parts[0]),
                  let end = parseTimestamp(parts[1])
            else { continue }
            let body = lines.suffix(from: timingIndex + 1).joined(separator: "\n")
            let cleaned = stripTags(body)
            if !cleaned.isEmpty {
                cues.append(SubtitleCue(start: start, end: end, text: cleaned))
            }
        }
        return cues
    }

    private static func parseTimestamp(_ raw: String) -> Double? {
        let cleaned = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: ",", with: ".")
        let parts = cleaned.split(separator: ":").map(String.init)
        guard parts.count >= 2 else { return nil }
        let hours: Double
        let minutes: Double
        let secondsPart: String
        if parts.count >= 3 {
            hours = Double(parts[0]) ?? 0
            minutes = Double(parts[1]) ?? 0
            secondsPart = parts[2]
        } else {
            hours = 0
            minutes = Double(parts[0]) ?? 0
            secondsPart = parts[1]
        }
        guard let seconds = Double(secondsPart.split(separator: " ").first.map(String.init) ?? secondsPart) else {
            return nil
        }
        return hours * 3600 + minutes * 60 + seconds
    }

    private static func stripTags(_ text: String) -> String {
        text.replacingOccurrences(of: #"<[^>]+>"#, with: "", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }
}

enum CaptionPicker {
    static func preferredEnglish(from captions: [CaptionTrack]) -> CaptionTrack? {
        let english = captions.filter { isEnglish($0) }
        guard !english.isEmpty else { return captions.first }
        // Prefer non-forced, MovieBox/Cinejoy sidecar over unknown.
        return english.first { !$0.languageName.lowercased().contains("forced") }
            ?? english.first
    }

    static func isEnglish(_ caption: CaptionTrack) -> Bool {
        isEnglishLabel(caption.language) || isEnglishLabel(caption.languageName)
    }

    static func isEnglishLabel(_ raw: String) -> Bool {
        let value = raw.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        if value.isEmpty || value == "off" { return false }
        if value.hasPrefix("en") { return true }
        if value.contains("english") { return true }
        return false
    }

    static func label(for caption: CaptionTrack) -> String {
        let name = caption.languageName.trimmingCharacters(in: .whitespacesAndNewlines)
        if !name.isEmpty { return name }
        let lan = caption.language.trimmingCharacters(in: .whitespacesAndNewlines)
        return lan.isEmpty ? "Subtitle" : lan.uppercased()
    }

    /// Map a previous picker label onto a new caption list (VX "English" → CJ "English (123)").
    static func rematchLabel(_ previous: String, in captions: [CaptionTrack], labels: [String: CaptionTrack]) -> String? {
        if previous == "Off" { return nil }
        if labels[previous] != nil { return previous }
        if let byURL = labels.first(where: { $0.key.caseInsensitiveCompare(previous) == .orderedSame })?.key {
            return byURL
        }
        if isEnglishLabel(previous), let english = preferredEnglish(from: captions) {
            return labels.first(where: { $0.value.url == english.url })?.key
                ?? Self.label(for: english)
        }
        let needle = previous.lowercased()
        let langHint = needle.split(whereSeparator: { $0 == " " || $0 == "(" || $0 == "-" }).first.map(String.init) ?? needle
        if let match = captions.first(where: {
            let lan = $0.language.lowercased()
            let name = $0.languageName.lowercased()
            return (!langHint.isEmpty && (lan.hasPrefix(langHint) || name.hasPrefix(langHint) || name.contains(langHint)))
        }) {
            return labels.first(where: { $0.value.url == match.url })?.key ?? Self.label(for: match)
        }
        return nil
    }
}
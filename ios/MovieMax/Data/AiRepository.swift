import Foundation

/// On-device recommendation helper.
///
/// The old implementation proxied OpenAI through MovieMax's backend. With no
/// accounts or backend, this uses TMDB's catalog and simple mood/genre matching.
struct AiRepository {
    private struct Mood {
        var genre: String?
        var channelId: Int?
        var label: String
    }

    func chat(message: String, context: String? = nil) async throws -> AiChatResult {
        let mood = Self.detectMood(in: message)
        var items: [MediaItem] = []

        if let genre = mood.genre {
            if let channelId = mood.channelId {
                items = await fetch(genre: genre, channelId: channelId)
            } else {
                async let movies = fetch(genre: genre, channelId: 1)
                async let shows = fetch(genre: genre, channelId: 2)
                items = Self.interleave(await movies, await shows)
            }
        }

        if items.isEmpty {
            let trimmed = Self.searchTerm(from: message)
            if trimmed.count >= 2,
               let found = await TmdbBrowseClient.search(query: trimmed, page: 1, perPage: 12),
               !found.isEmpty {
                items = found
            }
        }

        if items.isEmpty {
            items = await trending()
        }

        var seen = Set<String>()
        let picks = items.filter { item in
            let key = item.id.isEmpty ? item.title.lowercased() : item.id
            return seen.insert(key).inserted
        }.prefix(10)

        guard !picks.isEmpty else {
            throw APIError.message("No recommendations yet. Try a genre like comedy, horror, or sci-fi.")
        }

        let recommendations = picks.map { item in
            AiRecommendation(title: item.title, reason: reason(for: item, mood: mood))
        }
        let reply = "Here are some \(mood.label) picks from TMDB."
        return AiChatResult(reply: reply, recommendations: Array(recommendations), unlocked: false)
    }

    private func fetch(genre: String, channelId: Int) async -> [MediaItem] {
        do {
            return try await ContentRepository().filter(
                page: 1,
                perPage: 10,
                channelId: channelId,
                genre: genre
            ).items
        } catch {
            return []
        }
    }

    private func trending() async -> [MediaItem] {
        if let hot = try? await ContentRepository().hot() {
            return Self.interleave(hot.movies, hot.shows)
        }
        return []
    }

    private func reason(for item: MediaItem, mood: Mood) -> String {
        var bits: [String] = []
        if let year = item.year, !year.isEmpty { bits.append(year) }
        if let rating = item.imdbRating, rating > 0 {
            bits.append(String(format: "rated %.1f", rating))
        }
        if bits.isEmpty {
            return "A \(mood.label) recommendation."
        }
        return "A \(mood.label) pick · \(bits.joined(separator: " · "))."
    }

    private static func detectMood(in message: String) -> Mood {
        let text = message.lowercased()
        let wantsTV = text.contains("series") || text.contains("show") || text.contains("tv")
        let wantsMovie = text.contains("movie") || text.contains("film")
        let channel: Int? = wantsTV && !wantsMovie ? 2 : (wantsMovie && !wantsTV ? 1 : nil)

        let genres: [(keys: [String], genre: String)] = [
            (["funny", "comedy", "laugh", "humor"], "Comedy"),
            (["scary", "horror", "creepy", "spooky"], "Horror"),
            (["action", "explosive", "adventure"], "Action"),
            (["romantic", "romance", "love", "date night"], "Romance"),
            (["sci-fi", "science fiction", "space"], "Sci-Fi"),
            (["thriller", "suspense", "mystery"], "Thriller"),
            (["anime", "animated", "animation"], "Animation"),
            (["drama", "emotional", "sad"], "Drama"),
            (["crime", "heist", "detective"], "Crime"),
            (["documentary", "true story"], "Documentary"),
            (["family", "kids", "children"], "Family"),
            (["fantasy", "magic"], "Fantasy"),
        ]

        for entry in genres {
            if entry.keys.contains(where: { text.contains($0) }) {
                let label: String
                if let channel {
                    label = channel == 2 ? "\(entry.genre.lowercased()) series" : "\(entry.genre.lowercased()) movie"
                } else {
                    label = entry.genre.lowercased()
                }
                return Mood(genre: entry.genre, channelId: channel, label: label)
            }
        }

        let label: String
        if let channel {
            label = channel == 2 ? "trending series" : "trending movie"
        } else {
            label = "trending"
        }
        return Mood(genre: nil, channelId: channel, label: label)
    }

    private static func searchTerm(from message: String) -> String {
        let stopwords: Set<String> = [
            "i", "want", "wanna", "watch", "something", "like", "a", "an", "the",
            "movie", "movies", "film", "films", "show", "shows", "series", "please",
            "recommend", "recommendations", "for", "me", "what", "should", "can",
            "you", "suggest", "some", "good", "great", "best", "tonight", "today",
            "mood", "in", "the", "about", "with", "and", "or", "to", "of",
        ]
        return message
            .components(separatedBy: CharacterSet.alphanumerics.inverted)
            .map { $0.lowercased() }
            .filter { !$0.isEmpty && !stopwords.contains($0) }
            .joined(separator: " ")
    }

    private static func interleave(_ first: [MediaItem], _ second: [MediaItem]) -> [MediaItem] {
        var result: [MediaItem] = []
        let count = max(first.count, second.count)
        for index in 0..<count {
            if index < first.count { result.append(first[index]) }
            if index < second.count { result.append(second[index]) }
        }
        return result
    }
}

import Foundation

struct LivePlayback {
    var url: String
    var headers: [String: String]
    var fallbackURL: String?
}

/// Live sports aggregation — same providers as MovieMax-TV `LiveSportsClient`.
struct LiveRepository {
    func matches() async -> [LiveMatch] {
        async let bbnaija = TheMemeTvClient.fetchBbnaijaMatches()
        async let sporty = SportyTvClient.fetchMatches()
        async let swiss = ScoreSwissClient.fetchMatches()

        let all = await bbnaija + sporty + swiss
        return dedupe(all)
    }

    func resolvePlayback(_ match: LiveMatch) async -> LivePlayback {
        if SportyTvClient.isSportyMatch(match),
           let resolved = await SportyTvClient.resolvePlayback(match) {
            return resolved
        }
        if FawaClient.isFawaMatch(match) {
            return FawaClient.resolvePlayback(match)
        }
        let direct = FawaClient.unwrapProxy(match.link)
        return LivePlayback(
            url: direct.isEmpty ? match.link : direct,
            headers: match.streamHeaders,
            fallbackURL: match.link.takeIf { !$0.isEmpty && $0 != direct }
        )
    }

    private func dedupe(_ matches: [LiveMatch]) -> [LiveMatch] {
        var seen = Set<String>()
        return matches.filter { match in
            let key = !match.id.isEmpty ? match.id : (!match.link.isEmpty ? match.link : match.name)
            guard !match.link.isEmpty || match.id.hasPrefix("sportytv-") else { return false }
            return seen.insert(key).inserted
        }
    }
}

private extension String {
    func takeIf(_ predicate: (String) -> Bool) -> String? {
        predicate(self) ? self : nil
    }
}

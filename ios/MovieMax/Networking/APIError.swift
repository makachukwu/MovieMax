import Foundation

enum APIError: LocalizedError {
    case invalidURL
    case http(Int, String)
    case decoding
    case message(String)

    var errorDescription: String? {
        switch self {
        case .invalidURL: return "Invalid URL"
        case .http(let code, let body): return "HTTP \(code): \(body)"
        case .decoding: return "Could not read server response"
        case .message(let text): return text
        }
    }
}

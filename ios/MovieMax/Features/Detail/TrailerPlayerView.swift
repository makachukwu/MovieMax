import AVFoundation
import SwiftUI
import WebKit

struct TrailerPlayerView: View {
    let title: String
    let urlString: String

    @Environment(\.dismiss) private var dismiss
    @StateObject private var playerModel = NetflixPlayerModel()
    @State private var mode: Mode = .loading
    @State private var error: String?

    private enum Mode {
        case loading
        case youtube
        case direct
        case failed
    }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            switch mode {
            case .loading:
                ProgressView().tint(.white)
            case .youtube:
                YouTubeEmbedView(urlString: urlString)
                    .ignoresSafeArea()
                youtubeChrome
            case .direct:
                NetflixPlayerView(
                    model: playerModel,
                    title: title,
                    subtitle: "Trailer",
                    sources: [],
                    selected: nil,
                    onSelectSource: { _ in },
                    onClose: close
                )
            case .failed:
                VStack(spacing: 12) {
                    Text(error ?? "Trailer unavailable")
                        .foregroundStyle(.white)
                        .multilineTextAlignment(.center)
                    if let watchURL = YouTubeEmbedView.watchURL(from: urlString) {
                        Link("Watch on YouTube", destination: watchURL)
                            .foregroundStyle(MovieMaxTheme.cyan)
                    }
                    Button("Close") { close() }
                        .foregroundStyle(.white.opacity(0.85))
                }
                .padding()
            }
        }
        .navigationBarBackButtonHidden(true)
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .statusBarHidden(true)
        .task {
            OrientationLock.lockLandscape()
            start()
        }
        .onDisappear {
            playerModel.teardown()
            OrientationLock.unlockAll()
        }
    }

    private var youtubeChrome: some View {
        VStack {
            HStack {
                Spacer()
                Button(action: close) {
                    Image(systemName: "xmark.circle.fill")
                        .font(.title)
                        .foregroundStyle(.white.opacity(0.9))
                        .padding()
                }
            }
            Spacer()
            if let watchURL = YouTubeEmbedView.watchURL(from: urlString) {
                Link(destination: watchURL) {
                    Text("Open in YouTube")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.black)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(MovieMaxTheme.cyan)
                        .clipShape(Capsule())
                }
                .padding(.bottom, 28)
            }
        }
    }

    private func close() {
        playerModel.teardown()
        OrientationLock.unlockAll()
        dismiss()
    }

    private func start() {
        let lower = urlString.lowercased()
        if lower.contains("youtube.com") || lower.contains("youtu.be") {
            mode = .youtube
            return
        }
        guard let url = URL(string: urlString) else {
            error = "Invalid trailer URL"
            mode = .failed
            return
        }
        PlaybackAudio.activate()
        playerModel.replace(with: AVPlayerItem(url: url))
        mode = .direct
    }
}

private struct YouTubeEmbedView: UIViewRepresentable {
    let urlString: String

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []
        let webView = WKWebView(frame: .zero, configuration: config)
        webView.isOpaque = false
        webView.backgroundColor = .black
        webView.scrollView.isScrollEnabled = false
        webView.navigationDelegate = context.coordinator

        // YouTube error 152/153 in WKWebView = missing/invalid Referer.
        // Serve the iframe from our HTTPS origin and pass matching `origin=`.
        let origin = AppConfig.webBase
        let key = youtubeKey(from: urlString)
        let embedURL: String
        if let key {
            embedURL = TmdbBrowseClient.youtubeEmbedURL(key)
        } else if urlString.contains("/embed/") {
            embedURL = urlString
        } else {
            embedURL = urlString
        }

        let html = """
        <!DOCTYPE html><html><head>
        <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1">
        <meta name="referrer" content="strict-origin-when-cross-origin">
        <style>html,body{margin:0;padding:0;background:#000;height:100%;overflow:hidden;}
        .wrap{position:fixed;inset:0;} iframe{width:100%;height:100%;border:0;}</style>
        </head><body><div class="wrap">
        <iframe
          src="\(embedURL)"
          referrerpolicy="strict-origin-when-cross-origin"
          allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share"
          allowfullscreen
          playsinline></iframe>
        </div></body></html>
        """
        webView.loadHTMLString(html, baseURL: URL(string: origin))
        return webView
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator() }

    final class Coordinator: NSObject, WKNavigationDelegate {}

    static func watchURL(from raw: String) -> URL? {
        guard let key = youtubeKey(from: raw), !key.isEmpty else { return nil }
        return URL(string: "https://www.youtube.com/watch?v=\(key)")
    }

    private static func youtubeKey(from raw: String) -> String? {
        if let components = URLComponents(string: raw) {
            if let host = components.host?.lowercased(),
               host.contains("youtu.be"),
               let key = components.path.split(separator: "/").first.map(String.init),
               !key.isEmpty {
                return key.components(separatedBy: "?").first
            }
            if let key = components.queryItems?.first(where: { $0.name == "v" })?.value, !key.isEmpty {
                return key
            }
            let parts = components.path.split(separator: "/")
            if let embedIdx = parts.firstIndex(of: "embed"), embedIdx + 1 < parts.count {
                return String(parts[embedIdx + 1]).components(separatedBy: "?").first
            }
        }
        return nil
    }

    private func youtubeKey(from raw: String) -> String? {
        Self.youtubeKey(from: raw)
    }
}

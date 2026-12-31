import SwiftUI

/// Cached remote image — avoids blank AsyncImage stalls on Home.
struct RemotePoster: View {
    let urlString: String?
    var title: String = ""
    /// Posters fill; logos / wordmarks should fit so transparency reads correctly.
    var contentMode: ContentMode = .fill

    @State private var image: UIImage?
    @State private var failed = false
    @State private var loadedURL: URL?

    var body: some View {
        ZStack {
            if contentMode == .fill {
                MovieMaxTheme.surface
            }
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .aspectRatio(contentMode: contentMode)
                    .frame(
                        maxWidth: .infinity,
                        maxHeight: .infinity,
                        alignment: contentMode == .fit ? .leading : .center
                    )
            } else if failed || resolvedURL == nil {
                if contentMode == .fill {
                    Text(title.isEmpty ? "" : String(title.prefix(1)).uppercased())
                        .font(.title2.bold())
                        .foregroundStyle(.white.opacity(0.55))
                }
            } else if contentMode == .fill {
                // Static placeholder — animated shimmer on every poster tanks Home scroll FPS.
                ShimmerBlock(cornerRadius: 0, animated: false)
            }
        }
        .frame(minWidth: 0, maxWidth: .infinity, minHeight: 0, maxHeight: .infinity)
        .clipped()
        .task(id: urlString) { await load() }
    }

    private var resolvedURL: URL? {
        guard var raw = urlString?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else {
            return nil
        }
        if raw.hasPrefix("//") {
            raw = "https:\(raw)"
        }
        return URL(string: raw)
    }

    @MainActor
    private func load() async {
        guard let url = resolvedURL else {
            image = nil
            loadedURL = nil
            failed = true
            return
        }
        // Keep the current image visible while reloading the same URL.
        if loadedURL != url {
            image = nil
            failed = false
        }
        if let cached = ImageCache.shared.image(for: url) {
            image = cached
            loadedURL = url
            failed = false
            return
        }
        do {
            let (data, response) = try await URLSession.shared.data(from: url)
            guard !Task.isCancelled else { return }
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode),
                  let loaded = UIImage(data: data)
            else {
                failed = true
                return
            }
            ImageCache.shared.store(loaded, for: url)
            image = loaded
            loadedURL = url
            failed = false
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled else { return }
            failed = true
        }
    }
}

enum ImageCache {
    static let shared = ImageCacheStore()
}

final class ImageCacheStore {
    private let cache = NSCache<NSURL, UIImage>()

    func image(for url: URL) -> UIImage? {
        cache.object(forKey: url as NSURL)
    }

    func store(_ image: UIImage, for url: URL) {
        cache.setObject(image, forKey: url as NSURL)
    }
}

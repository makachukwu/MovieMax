import SwiftUI

// MARK: - Core shimmer (cheap — no mask / blendMode per view)

private enum ShimmerPalette {
    static let base = Color(red: 42 / 255, green: 42 / 255, blue: 42 / 255)
    static let highlight = Color(red: 72 / 255, green: 72 / 255, blue: 72 / 255)
}

/// Soft pulse shared via TimelineView — far cheaper than per-view `withAnimation` + mask.
struct ShimmerBlock: View {
    var cornerRadius: CGFloat = 8
    /// When false, renders a static placeholder (use on posters so Home stays smooth).
    var animated: Bool = true

    var body: some View {
        if animated {
            TimelineView(.animation(minimumInterval: 1.0 / 24.0, paused: false)) { context in
                let t = context.date.timeIntervalSinceReferenceDate
                let phase = (sin(t * .pi * 1.6) + 1) * 0.5 // 0…1
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .fill(
                        LinearGradient(
                            colors: [
                                ShimmerPalette.base,
                                ShimmerPalette.highlight.opacity(0.45 + 0.4 * phase),
                                ShimmerPalette.base,
                            ],
                            startPoint: UnitPoint(x: -0.2 + phase, y: 0.5),
                            endPoint: UnitPoint(x: 0.4 + phase, y: 0.5)
                        )
                    )
            }
        } else {
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .fill(ShimmerPalette.base)
        }
    }
}

extension View {
    /// Prefer `ShimmerBlock` for placeholders. Kept for rare one-off overlays.
    func shimmering(active: Bool = true) -> some View {
        opacity(active ? 1 : 1)
    }
}

// MARK: - Layout presets

struct HomeShimmer: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            ForEach(0..<3, id: \.self) { _ in
                VStack(alignment: .leading, spacing: 10) {
                    ShimmerBlock(cornerRadius: 4)
                        .frame(width: 140, height: 16)
                        .padding(.horizontal)
                    // Must be a horizontal ScrollView — a plain HStack of posters
                    // is wider than the phone and widens the parent ScrollView,
                    // clipping the "For …" title and every row.
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 10) {
                            ForEach(0..<6, id: \.self) { _ in
                                ShimmerBlock()
                                    .frame(width: 120, height: 180)
                            }
                        }
                        .padding(.horizontal)
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.top, 8)
        .padding(.bottom, 24)
    }
}

struct PosterGridShimmer: View {
    var columns: Int = 3
    var count: Int = 6

    private var grid: [GridItem] {
        Array(repeating: GridItem(.flexible(), spacing: 10), count: max(columns, 1))
    }

    var body: some View {
        LazyVGrid(columns: grid, spacing: 12) {
            ForEach(0..<count, id: \.self) { _ in
                ShimmerBlock()
                    .aspectRatio(2 / 3, contentMode: .fit)
            }
        }
        .padding()
        .drawingGroup(opaque: false)
    }
}

struct DetailShimmer: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            ShimmerBlock(cornerRadius: 0)
                .frame(height: 360)
            VStack(alignment: .leading, spacing: 12) {
                ShimmerBlock(cornerRadius: 6)
                    .frame(width: 220, height: 28)
                HStack(spacing: 8) {
                    ForEach(0..<3, id: \.self) { i in
                        ShimmerBlock(cornerRadius: 14)
                            .frame(width: i == 0 ? 72 : 56, height: 28)
                    }
                }
                ShimmerBlock().frame(height: 48)
                ShimmerBlock().frame(height: 48)
                ForEach(0..<3, id: \.self) { i in
                    ShimmerBlock(cornerRadius: 4)
                        .frame(maxWidth: i == 2 ? 160 : .infinity)
                        .frame(height: 12)
                }
            }
            .padding()
        }
        .drawingGroup(opaque: false)
    }
}

struct ListRowShimmer: View {
    var rows: Int = 5

    var body: some View {
        VStack(spacing: 12) {
            ForEach(0..<rows, id: \.self) { _ in
                HStack(spacing: 12) {
                    ShimmerBlock()
                        .frame(width: 64, height: 96)
                    VStack(alignment: .leading, spacing: 8) {
                        ShimmerBlock(cornerRadius: 4).frame(height: 14)
                        ShimmerBlock(cornerRadius: 4).frame(width: 120, height: 12)
                        ShimmerBlock(cornerRadius: 4).frame(width: 80, height: 10)
                    }
                    Spacer(minLength: 0)
                }
                .padding(.horizontal)
            }
        }
        .padding(.vertical, 16)
        .drawingGroup(opaque: false)
    }
}

struct LiveListShimmer: View {
    var body: some View {
        ScrollView(.vertical, showsIndicators: false) {
            VStack(spacing: 10) {
                ForEach(0..<8, id: \.self) { _ in
                    HStack(spacing: 12) {
                        ShimmerBlock(cornerRadius: 6)
                            .frame(width: 64, height: 40)
                        VStack(alignment: .leading, spacing: 8) {
                            ShimmerBlock(cornerRadius: 4)
                                .frame(maxWidth: .infinity)
                                .frame(height: 14)
                            ShimmerBlock(cornerRadius: 4)
                                .frame(width: 140, height: 11)
                        }
                        Spacer(minLength: 0)
                        ShimmerBlock(cornerRadius: 10)
                            .frame(width: 28, height: 28)
                    }
                    .padding(12)
                    .background(MovieMaxTheme.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 28)
            .frame(maxWidth: .infinity, alignment: .topLeading)
        }
    }
}

struct PlayerLoadingShimmer: View {
    var body: some View {
        ProgressView().tint(.white)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

struct CenterShimmer: View {
    var size: CGFloat = 72

    var body: some View {
        ProgressView().tint(MovieMaxTheme.cyan)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

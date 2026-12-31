import SwiftUI

/// Shared motion tokens — respects Reduce Motion.
enum Motion {
    static var reduceMotion: Bool {
        UIAccessibility.isReduceMotionEnabled
    }

    static let snappy = Animation.spring(response: 0.32, dampingFraction: 0.86)
    static let soft = Animation.spring(response: 0.45, dampingFraction: 0.9)
    static let quick = Animation.easeOut(duration: 0.22)

    static func staggerDelay(index: Int, step: Double = 0.04, cap: Int = 10) -> Double {
        Double(min(index, cap)) * step
    }
}

/// Fade + slight rise on appear (Flutter EntranceFader equivalent).
struct EntranceFade: ViewModifier {
    var delay: Double = 0
    var offsetY: CGFloat = 14
    @State private var shown = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        content
            .opacity(shown || reduceMotion ? 1 : 0)
            .offset(y: shown || reduceMotion ? 0 : offsetY)
            // `.task` is more reliable than `onAppear` inside nested ScrollViews /
            // GeometryReader — otherwise Home posters can stay invisible until refresh.
            .task(id: "\(delay)-\(offsetY)") {
                if reduceMotion {
                    shown = true
                    return
                }
                if delay > 0 {
                    try? await Task.sleep(nanoseconds: UInt64(delay * 1_000_000_000))
                }
                guard !Task.isCancelled else { return }
                withAnimation(Motion.soft) {
                    shown = true
                }
            }
    }
}

extension View {
    func entranceFade(delay: Double = 0, offsetY: CGFloat = 14) -> some View {
        modifier(EntranceFade(delay: delay, offsetY: offsetY))
    }
}

/// Subtle press scale for posters / chips / buttons.
struct PressScaleButtonStyle: ButtonStyle {
    var scale: CGFloat = 0.96

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed && !reduceMotion ? scale : 1)
            .animation(reduceMotion ? nil : Motion.quick, value: configuration.isPressed)
    }
}

extension ButtonStyle where Self == PressScaleButtonStyle {
    static var pressScale: PressScaleButtonStyle { PressScaleButtonStyle() }
}

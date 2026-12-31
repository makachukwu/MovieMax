import Foundation
import Combine

/// Phone-only playback prefs (not used on TV targets).
enum PlaybackQualityMode: String, CaseIterable, Identifiable {
    case auto
    case max1080
    case dataSaver // 720p cap
    case lowData // 480p cap

    var id: String { rawValue }

    var title: String {
        switch self {
        case .auto: return "Auto (Best)"
        case .max1080: return "1080p max"
        case .dataSaver: return "Data Saver (720p)"
        case .lowData: return "Low Data (480p)"
        }
    }

    var detail: String {
        switch self {
        case .auto: return "Prefer the best available stream"
        case .max1080: return "Cap playback at Full HD"
        case .dataSaver: return "Cap at 720p to use less mobile data"
        case .lowData: return "Cap at 480p for tight data plans"
        }
    }

    /// `nil` means no height cap.
    var maxHeight: Int? {
        switch self {
        case .auto: return nil
        case .max1080: return 1080
        case .dataSaver: return 720
        case .lowData: return 480
        }
    }
}

/// User-selectable subtitle text size. The same percentage-of-height value
/// drives both our sidecar overlay and AVPlayer's embedded caption renderer,
/// so every subtitle track scales together on iPhone, iPad and Mac.
enum SubtitleSize: String, CaseIterable, Identifiable {
    case small
    case medium
    case large
    case extraLarge

    var id: String { rawValue }

    var title: String {
        switch self {
        case .small: return "Small"
        case .medium: return "Medium"
        case .large: return "Large"
        case .extraLarge: return "Extra Large"
        }
    }

    /// Percentage of the video/player height.
    var heightPercent: Double {
        switch self {
        case .small: return 4.0
        case .medium: return 5.2
        case .large: return 6.6
        case .extraLarge: return 8.4
        }
    }
}

final class PlaybackSettingsStore: ObservableObject {
    static let shared = PlaybackSettingsStore()

    @Published var qualityMode: PlaybackQualityMode {
        didSet { UserDefaults.standard.set(qualityMode.rawValue, forKey: Self.qualityKey) }
    }

    @Published var subtitleSize: SubtitleSize {
        didSet { UserDefaults.standard.set(subtitleSize.rawValue, forKey: Self.subtitleSizeKey) }
    }

    private static let qualityKey = "moviemax.playback.quality_mode"
    private static let subtitleSizeKey = "moviemax.playback.subtitle_size"

    private init() {
        let raw = UserDefaults.standard.string(forKey: Self.qualityKey) ?? PlaybackQualityMode.auto.rawValue
        qualityMode = PlaybackQualityMode(rawValue: raw) ?? .auto
        let sizeRaw = UserDefaults.standard.string(forKey: Self.subtitleSizeKey) ?? SubtitleSize.medium.rawValue
        subtitleSize = SubtitleSize(rawValue: sizeRaw) ?? .medium
    }
}

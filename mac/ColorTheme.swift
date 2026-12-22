import Foundation
import Observation

enum ColorTheme: String, CaseIterable {
    case neutral = "Neutral White"
    case warm = "Warm Ivory"
    case contrast = "High Contrast"
    case original = "Original"

    var detail: String {
        switch self {
        case .neutral: "White headings, gold controls and turquoise power traces."
        case .warm: "Warm ivory text with amber controls and power traces."
        case .contrast: "Monochrome readings, colored indicators and lilac controls."
        case .original: "Classic turquoise headings, controls and power traces."
        }
    }
}

@Observable final class ThemePreferences {
    static let shared = ThemePreferences()
    private let defaults: UserDefaults
    private static let key = "MeterColorTheme"
    var selection: ColorTheme {
        didSet { defaults.set(selection.rawValue, forKey: Self.key) }
    }

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        selection = defaults.string(forKey: Self.key).flatMap(ColorTheme.init(rawValue:)) ?? .neutral
    }
}

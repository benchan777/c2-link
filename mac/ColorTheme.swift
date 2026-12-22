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

struct SettingsSearch {
    private static let terms = [
        "Recording activity":"automatic idle detection threshold power start confirmation timeout recording buffers before after discard manual advanced export presets short sessions continuous",
        "Recording sync":"synology nas file station server ip address port folder dsm account password certificate sha-256 sign in automatic credentials clean up metadata recent",
        "Appearance":"theme color colour neutral white high contrast warm ivory original mode system light dark transparency motion",
        "Storage":"recording previews clear cache save continuous sessions locally local recordings finder csv",
        "Connection":"bluetooth ble c2 pro connect saved meter launch automatically reconnect notify notification unexpected disconnect sample rate sps",
        "USB meters":"c2 pro km003c power-z alientek check slots automatically diagnostics import recordings",
        "Alerts":"high power watts low current amps sound limit",
        "Diagnostics":"bluetooth connection log checks copy save report freeze signal",
        "About":"c2 link version build"
    ]
    let query:String
    var active:Bool { !query.isEmpty }
    func matches(_ title:String)->Bool {
        let text = title + " " + (Self.terms[title] ?? "")
        return query.split(whereSeparator: { $0.isWhitespace }).allSatisfy {
            text.localizedCaseInsensitiveContains(String($0))
        }
    }
    var hasResults:Bool { Self.terms.keys.contains(where:matches) }
}

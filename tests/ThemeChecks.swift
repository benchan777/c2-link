import Foundation
import Observation

@main struct ThemeChecks {
    static func main() {
        precondition(SettingsSearch(query:"").matches("About"))
        precondition(SettingsSearch(query:"SAMPLE rate").matches("Connection"))
        precondition(SettingsSearch(query:"warm ivory").matches("Appearance"))
        precondition(SettingsSearch(query:"NAS").matches("Recording sync"))
        precondition(!SettingsSearch(query:"buffers").matches("Storage"))
        precondition(!SettingsSearch(query:"nothing matches").hasResults)
        let suite = "ThemeChecks." + UUID().uuidString
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        for mode in 0...2 {
            defaults.set(mode, forKey: "Appearance")
            defaults.removeObject(forKey: "MeterColorTheme")
            let preferences = ThemePreferences(defaults: defaults)
            precondition(preferences.selection == .neutral)
            for theme in ColorTheme.allCases {
                let changed = DispatchSemaphore(value: 0)
                _ = withObservationTracking { preferences.selection } onChange: { changed.signal() }
                let previous = preferences.selection
                preferences.selection = theme
                if previous != theme { precondition(changed.wait(timeout: .now()) == .success) }
                precondition(ThemePreferences(defaults: defaults).selection == theme)
                precondition(defaults.integer(forKey: "Appearance") == mode)
            }
        }
        defaults.set("unknown", forKey: "MeterColorTheme")
        precondition(ThemePreferences(defaults: defaults).selection == .neutral)
        print("Theme selection, observation and persistence passed")
    }
}

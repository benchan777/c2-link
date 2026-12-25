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
        let label="Idle timeout and idle detection"
        let matches=SettingsSearch(query:"IDLE time").highlights(in:label)
        precondition(matches.map{String(label[$0])} == ["Idle","idle","time"])
        precondition(SettingsSearch(query:"").highlights(in:label).isEmpty)
        precondition(SettingsSearch(query:"hide details").matches("Recording sync"))
        defaults.set(true,forKey:"settings.expanded.Custom")
        for open in [false,true] {
            SettingsSearch.setAll(open,defaults:defaults)
            for name in ["Recording activity","Recording sync","Appearance","Storage","Connection","USB meters","Alerts","Diagnostics","About"] {
                precondition(defaults.object(forKey:"settings.expanded."+name) as? Bool == open)
            }
            precondition(defaults.bool(forKey:"settings.expanded.Custom"))
        }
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

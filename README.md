# C2 Link 2.0

C2 Link reads the Alientek C2 Pro over Bluetooth and imports its two offline recording slots over USB. Each platform writes the same seven-column ATK-C CSV format. Install the ZIP for Apple Silicon or the APK for Android from Releases.

## Use

- **Monitor** connects to the meter, records CSV and tracks the current session. A deliberate pause closes the time gap. A connection interruption leaves the gap in the recording. Reset leaves a fresh session paused until Resume.
- **Recordings** opens a full graph. Select traces, zoom the plot or drag the overview. The selected sample shows accumulated energy and its percentage of calculated energy. The meter's independent total can differ. Set a reference to measure change between samples. Smoothing affects display only.
- **Device** reads stored recordings through the meter's PC port. Use a USB data cable. On Android allow USB access and keep the transfer panel open. Reimporting the same samples from a slot reuses the local copy. The meter retains its originals.

On Mac, use Command-O or drop a CSV. Select Compare on the first recording, then open a second power preview in a new window. The inspector shows the current graph sample. Use the arrow keys to move one sample, Shift-drag for interval totals, and Option-click a trace to isolate it. The menu bar shows live power. Command-comma opens Settings. Automatic session CSVs and imported slots are under ~/Library/Application Support/C2 Link. Automatic session retention can be disabled for new sessions.

On Android, tap a secondary value to make it the headline. Add the Quick Settings tile to launch the app or use the home screen widget for live power. The connected-device foreground service records independently of the screen. Allow Nearby Devices and notifications. Battery exemption is optional. A service restart can split a recording into separate files. Library comparisons align power previews by relative position. Open the full graph for exact readings.

## Build and checks

- Run bash tests/run.sh with a C compiler and JDK 17 or later. Tests create synthetic recordings in a temporary directory.
- Mac uses Xcode 26.1.1, SwiftUI, Charts and AppKit. Run bash mac/build.sh on an Apple Silicon Mac with this Xcode selected. The build script makes an ad hoc development ZIP targeting macOS 27.0. Release signing uses a separate local identity. No Apple notarization is provided.
- Android uses Gradle 9.4.1, AGP 9.2.1, Kotlin, Compose Material 3 and native Android graph views. Run gradle -p android assembleRelease with Android SDK 37. The unsigned output requires the existing private update key before distribution.
- Both build workflows are manually dispatched. The collection workflow stages binaries for local signing. Keep all signing keys and passwords outside the repository.

The CSV library and preferences remain compatible with existing installs. Graph previews are sampled. Verify meter operation on hardware before relying on a long recording.

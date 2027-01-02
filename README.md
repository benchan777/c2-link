# C2 Link · macOS and Android

C2 Link reads the Alientek C2 Pro over Bluetooth and imports its two offline recording slots over USB. It also imports completed POWER-Z KM003C recordings over USB. Each platform writes the same seven-column ATK-C CSV format. Install the ZIP for Apple Silicon or the APK for Android from Releases.

## POWER-Z KM003C recordings

1. Finish recording on the KM003C. Connect its **HID/PC** port using a USB data cable and close any other meter app.
2. In **Recordings**, open the USB importer. Choose the KM003C if multiple meters are connected. On Android, use **Check recordings** to grant USB access when requested. The C2 Pro slot importer remains available.
3. Sort by filename, duration or meter Wh. Import one entry, select a batch or use **Import all new**. Entries already in the library are skipped. Cancellation keeps verified imports. Originals stay on the meter. Open saved sessions in **Recordings** even after unplugging the meter.
4. Compare **Processed** with **Original magnitudes** in the graph. Android places the switch under Viewer options. Raw/Smooth controls line rendering separately. Processing estimates total throughput across resets and temporary counter drops. An uncertain event means the true increment is unknown. These estimates cannot recover missing measurements.
5. **CSV** always uses the processed values. **JSON** preserves signed samples, direction and the independent meter totals. Those totals can differ from the last sample. The graph uses elapsed time because the meter does not supply a capture date. Unknown intervals allow JSON export only.

C2 Link 2.18 adds existing 2.17 KM003C imports to Recordings on startup and retains the original files. If you use [Synology sync](docs/synology.md), the next sync includes these imports and new ones, including original signed readings. Turn off automatic sync before upgrading if you want to keep them local. Update both devices for KM003C support. Bluetooth monitoring and the two onboard slots remain specific to the C2 Pro.

Find KM003C USB diagnostics in Settings. If a transfer fails, reconnect, refresh the catalog and select the entry again. The session log includes timing, sample counts and retry or failure details and omits measurements.

## Monitor and recording viewer

- Use the live graph options for scale and short time ranges. Choose **Latest** to leave inspection. Find sample rate under Device and manual recording, pause and session export under Recording activity in Settings.
- Filter Recordings by meter or connection using the source menu on Mac or Search and sort on Android. KM003C recordings show local import dates. Their full-size viewer shows the meter filename or your custom name.

- Click the Mac live plot to hold a reading. Click again to resume hover inspection or double-click to return to live. Holding the display leaves recording running.
- Expand **Session summary → Sampling** for charge and the live voltage-to-current ratio in ohms. The main summary prioritizes Wh.
- Use the saved graph presets to move between power and energy, electrical readings, the four main measurements and all six traces. In smaller windows use the trace menu or Android’s **Chart** settings. On Android, long-press a tile to isolate or restore it. On Mac, Option-click it.
- Hover over a recording on Mac or drag across the plot on Android to inspect a sample. **Selected** marks the reading retained after you stop inspecting. When voltage and power share a plot, voltage is solid green and power is solid cyan.
- Compare completed recordings by elapsed time to see how long each ran, or by percentage to line up sessions of different lengths. Comparison uses sampled previews. Open a recording for individual measurements.
- Both platforms keep the source files after a merge. Repeating an unchanged Android merge created in 2.14 reuses the matching local result. Changing the gap policy creates a separate result.

## Use

See [Synology recording sync](docs/synology.md) for optional two-way sync, setup and deletion behavior.


See [Automatic recording](docs/automatic-recording.md) for setup, recording ownership, measurement rules and hardware checks.


- **Monitor** connects to the meter, records CSV and tracks the current session. A deliberate pause closes the time gap. A connection interruption leaves the gap in the recording. Save and Reset keeps the connection open and starts fresh on the next reading.
- **Recordings** opens a full graph. Select traces, zoom the plot or drag the overview. The selected sample shows accumulated energy and its percentage of calculated energy. The meter's independent total can differ. Set a reference to measure change between samples. Smoothing affects display only.
- **USB recordings** reads stored recordings through the meter's PC port. Use a USB data cable. On Android allow USB access and keep the transfer panel open. Reimporting the same samples from a slot reuses the local copy. The meter retains its originals.

On Mac, use Command-1 for Monitor, Command-2 for Recordings and Command-3 or Command-comma for Settings. Use Scan in the toolbar, then Connect beside the meter. After the first verified connection, use Reconnect for that same meter or select Scan for another meter from the status menu. Select the status for signal, last response and Refresh power. Stop ends discovery. Cancel ends a pending reconnection. Select Compare on the first saved recording to use the library power preview. The inspector shows the current graph sample. Use the arrow keys to move one sample, Shift-drag for interval totals, and Option-click a trace to isolate it. The menu bar shows live power. Command-comma opens Settings. Automatic session CSVs and imported slots are under ~/Library/Application Support/C2 Link. Local storage can be disabled for new continuous sessions.

On Mac, select Bluetooth signal and turn on **Fit Signal** to see small changes. Hover over the signal indicator for the measurement time. Expand Advanced diagnostics to copy the raw USB PD fields.

### CSV files on Mac

- Use Command-O, Finder’s Open With menu, or the C2 Link Dock icon to preview external CSV files. Dropping files onto the main window or a graph opens a separate window for each file. Previews stay out of Recordings and sync until you choose **Add to Recordings**.
- On a window, hold Option while dropping to import only, or Shift to import and open. Shift takes priority when both are held. Import reuses matching saved copies. The File menu offers the same actions for multiple files.
- Choose **File → Compare Two CSVs…** and select two files together. From a completed CSV graph, choose **Compare with CSV…** (opposing arrows) to compare the current recording with one more file. Choose **Done** to leave comparison.
- A is the first file (solid), B the second (dashed). Select one or more measurement cards. Hover to read the nearest raw samples, B minus A and the difference as a percentage of the magnitude of A. A zero baseline has no relative percentage. Smooth changes only the drawing. The graph defaults to elapsed time. Duration (%) stretches each session to the same width. First active sample starts each trace when its power magnitude reaches the recording threshold. Session statistics always cover the full files. Missing readings and gaps show a dash. Comparing does not import either file.
- Energy (%) aligns each file by its share of the Wh gained between its first and last samples. This measures recording progress, not battery state of charge. Both files must have finite, nondecreasing Wh readings and a positive gain. Hover shows the nearest sample and its elapsed time in each file. At an exact plateau the first matching sample is used, except at 100% where the last sample is shown.
- In Compare CSVs, choose Overlay or Stacked. Stacked gives each selected measurement its own scale while sharing inspection and zoom. Click a plot to pin the cursor. Left and Right move to the previous or next distinct sample position across visible recordings. Escape or Unpin resumes hover. Endpoint labels appear above the visible plot.
- Choose a measurement preset or Option-click a card to isolate a trace. Custom restores the last manual combination. Drag either edge of the overview to resize the visible range, drag inside a zoomed selection to pan, or double-click the overview to reset.


On Android, use Scan to discover meters. Tap the connected status chip to refresh or disconnect. A long press in Recordings selects a completed row or edits a protected title. Open the settings drawer from the top left. Select Appearance to cycle System, Light and Dark, and choose wallpaper colors independently. In Recordings, use the USB button to read offline slots. Tap a recording to expand the power preview and choose Open graph. On Monitor, tap a secondary value to make it the headline. Add the Quick Settings tile to launch the app or use the home screen widget for live power. The connected-device foreground service records independently of the screen. Allow Nearby Devices and notifications. Battery exemption is optional. A service restart can split a recording into separate files. Library comparisons align power previews by relative position. Open the full graph for exact readings.

## Display conventions

Power is cyan, energy purple, voltage green and current orange. Unavailable live values use a dash. The Alientek C2 Pro measures one electrical path. Its two USB slots hold offline recordings, not simultaneous outputs. C2 Link keeps its own sampling rates, outage timing, pause semantics and independent meter and CSV energy totals. It does not estimate battery level or input losses from USB power.

Both platforms offer 15 and 30 seconds, 1, 5 and 15 minutes, and All for live traces. All uses a display-only overview that retains peaks and gaps from older readings. Removing a row from Mac Recordings leaves its CSV on disk. Use the recording viewer for longer intervals. Auto uses adaptive axes, Fit all includes extreme values, Zero-based includes zero, and Reset restores the time window. Open a recording in its own Mac window or a full-screen Android viewer. Expanding a recording in the list shows a sampled preview. Use the full viewer for raw data.

## Build and checks

- Run bash tests/run.sh with a C compiler and JDK 17 or later. Tests create synthetic recordings in a temporary directory.
- Mac supports a [local Linux cross-build](signing/README.md#linux-to-apple-silicon) with a private Apple SDK. The native build uses Xcode 26.1.1, SwiftUI with Liquid Glass, Canvas and Swift Charts. Run bash mac/build.sh on an Apple Silicon Mac with this Xcode selected. The build script makes an ad hoc development ZIP targeting macOS 27.0. Release signing uses a separate local identity. No Apple notarization is provided.
- Android uses Gradle 9.4.1, AGP 9.2.1, Kotlin, Compose Material 3, Compose Canvas and Glance. Run gradle -p android assembleRelease with Android SDK 37. The unsigned output requires the existing private update key before distribution.
- Use the [local build and release guide](signing/README.md) for platform selection, verification, signing and direct upload. GitHub Actions is an optional manual fallback. Keep all signing keys and passwords outside the repository.

The CSV library and preferences remain compatible with existing installs. Graph previews are sampled. Verify meter operation on hardware before relying on a long recording.

## UI architecture in 2.3

The Android activity hosts Compose. Material 3 handles navigation, dialogs, settings and transfer sheets. The live and recording canvases use the existing sample engine and file index. Android renders the Glance widget on the home screen and manages the notification, file picker and Bluetooth permission prompts. The Java foreground service owns the connection and recording independently of the UI.

On macOS the app scene owns the compact toolbar, graph and comparison windows, settings and menu bar. SwiftUI Canvas draws the live traces and interactive viewer. Swift Charts draws library power previews. Canvas overlays CSV comparisons. The Objective-C controller manages CoreBluetooth and USB, file access and the session. Each recorded graph owns a read-only C sample snapshot. A separate actor serializes projections and skips superseded requests. SwiftUI handles inspection, navigation and image export. System open and save panels, wheel input and application lifecycle hooks use macOS APIs.

### Reading graphs

- **Android** — Tap or drag to inspect. Pinch to zoom. Drag the overview to select a window, move it or adjust an edge. Long-press a trace to isolate it. Tap Ref to measure a change. Open Chart for scale, smoothing and layout.
- **Mac** — Hover to inspect. Scroll or pinch to zoom. Drag to pan or Shift-drag to measure a time interval. Press 1–6 to toggle traces or 0 to reset the viewport. Use Limits for manual axis bounds and Inspector for raw readings and differences.
- Axis limits and smoothing affect presentation only. The graph reads energy from the selected CSV row and compares it with the final recorded energy. The interval summary subtracts the starting reading. A meter total can differ from the integrated CSV total.

Android runs [Robolectric Compose checks](android/ci/README.md) with synthetic samples. Verify final installed APK behavior on the Pixel. Distribution uses the existing C2 Link signing identities.

### Investigating Bluetooth drops on Mac

Open **Settings → Diagnostics → Connection log and checks**. Clear the log before reproducing the problem. After the graph shows gaps, choose **Save report** or **Copy report**. The preview shows the newest 80 events. Freeze view pauses the preview only. The report includes up to 4,096 recent events in memory, current session timing and the OS version. It omits device identifiers, raw packets and electrical readings. The USB report is separate.

Compare EXCLUDED intervals with nearby poll schedule offsets, timer delays, blocked writes, retries, notification chunks, checksum failures, signal strength and disconnects. A long interval can occur without a disconnect. A reply after a retry cannot be assigned to an earlier poll with certainty. No energy is estimated during gaps.

Removing one or more completed recordings takes effect at confirmation. Original Mac CSVs stay on disk. When sync is configured the removal propagates on the next sync.

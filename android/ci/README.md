# Android release smoke tests

The Android job in Release builds prepares a disposable API 37 Google APIs Pixel in parallel with Gradle. To repeat just these tests against an existing unsigned Android artifact, run `gh workflow run launch.yml -f build=RUN_ID`. This does not stage or publish a release.

The self-targeted instrumentation APK uses Android UiAutomation against Compose's accessibility tree. It has its own process and no dependency on the app's obfuscated internals. The workflow signs the production APK temporarily for the emulator. It seeds a synthetic ten-minute CSV and checks the monitor, drawer, theme control, compact dark display, selection, history actions, viewer inspection, reference, smoothing, rotation, USB dialog, large fonts and tablet layout. The runner acquires each screenshot before proceeding, encodes it on a worker and joins all writes before passing. The host checks the ten files, instrumentation result and app process. Screens are for visual review, not pixel comparisons.

The SDK image cache rotates monthly. SDK Manager still checks revisions. The AVD key includes the emulator and image revisions and the Pixel setup script hash. The snapshot cache is saved before installing either APK or adding any CSV. Cold creation and cache uploads cost extra on a miss. Delete the corresponding pixel-clean cache if a runner update makes it unusable. No signing keys or runner credentials belong in either cache.

Recovery is limited to infrastructure failures, including SDK download, boot and transport errors. Missing controls, failed assertions, app crashes and incomplete screenshots block staging. Shared regression tests and signature checks remain separate. BLE radio behavior, real USB transfers and overnight recording still require hardware.

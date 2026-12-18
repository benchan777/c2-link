# Android checks

Use JDK 21, Gradle 9.4.1 and Android SDK 37. Run from the repository root with a persistent Gradle user home. This project uses the installed Gradle distribution.

```sh
gradle -p android testDebugUnitTest
gradle -p android testDebugUnitTest --offline --tests '*HomeTest.historySelectionRenameAndViewer'
gradle -p android assembleDebug --profile
bash tests/run.sh
```

Resolve dependencies online once per task and SDK revision before using offline mode. Gradle supplies the pinned Android 37 runtime for Robolectric. Reuse the checkout and daemon. Avoid clean, global task reruns and concurrent Gradle processes in one checkout.

Dispatch Android JVM checks for UI iteration. Release builds run the same Compose suite in parallel with the optimized APK and portable regressions. CI forces only the test task to run. Inspect the synthetic PNGs in compose-screens for visual regressions. Assertions cover interactions and state. Screenshots are review artifacts without a pixel comparison.

The optimized APK gets static package, launcher, ZIP integrity and DEX checks. Use signing/README.md for signing and verification. No emulator is required or run. Robolectric runs debug code and cannot validate startup of the installed R8 build.

## Pixel acceptance

Install the final signed APK over the existing version on the Pixel. Cold launch and check retained history, permissions and widget startup. Verify that the background recording switch defaults on. With it off, verify that rotating and opening the CSV picker keep monitoring active, then press Home and verify that monitoring stops and the file closes. Re-enable background recording before the screen-lock check. Connect the C2 Pro, record with the screen locked, interrupt and restore Bluetooth, then check recovery and exported totals. Import a USB slot twice and verify deduplication and graph navigation. Record the APK hash and device result separately from CI.

# Local releases

Use this path by default. Neither a push nor a tag starts a build. Batch changes on main and build once when ready. No runner registration or GitHub Actions minutes are required. GitHub Releases is still the download host.

## KM003C build dependencies

Use Rust stable 1.97 or later with rustup, Git and Python 3.9+. The first build needs network access to fetch the [pinned KM003C transport](https://github.com/benchan777/km003c-recordings/tree/c39974cfd63111245c5a021e4a368076fb8a7e0c) and locked Cargo dependencies. Gradle offline mode only controls Gradle downloads. The transport includes the modified km003c-rs library under MIT or Apache 2.0. Both license files ship with the applications.

- On Mac run `rustup target add aarch64-apple-darwin`. The build embeds the offline-log executable and signs it before the outer bundle.
- On Android set ANDROID_NDK_HOME to the NDK r30 directory and run `rustup target add aarch64-linux-android x86_64-linux-android armv7-linux-androideabi i686-linux-android`. The release must include all four native libraries. For JVM tests alone use `gradle -p android testDebugUnitTest -x buildKmNative`.
- For conversion tests alone run `rustc --edition=2024 --test km/project.rs -o /tmp/km-project-tests && /tmp/km-project-tests`.

## Plan and build

Use a clean checkout, Python 3.9+, Git, a C compiler and JDK 21. The shared tests use both C and Java. Use a full clone with tags for automatic selection. The GitHub CLI needs read access for planning and release write access only for publishing.

```sh
python3 signing/local.py plan
python3 signing/local.py build android --offline
python3 signing/local.py build mac
```

Run the relevant build on each host. Omit the platform for automatic selection or choose `both` on a Mac with both toolchains. Explicit platform builds make no GitHub requests. Auto compares production files to the most recent published release containing each platform within the last 100 stable releases. Missing history triggers a build or a Git error for unreachable commits. Fetch missing history before continuing. Documentation, tests and packaging scripts alone do not require new app versions. Run an explicit build for test or packaging changes.

- Android uses Gradle 9.4.1 and Android SDK 37. Set JAVA_HOME and ANDROID_HOME. Omit `--offline` to populate the dependency cache. Keep GRADLE_USER_HOME between builds. The build checks the Compose reports and screenshots, runs R8 and inspects the optimized APK. Keep the mapping file private.
- Mac uses Apple Silicon and Xcode 26.1.1. Select Xcode through DEVELOPER_DIR. The native checks exercise merges, sync, Bluetooth cancellation and recovery. The build creates an ad hoc ZIP for local signing. A Mac can run this command directly without a GitHub runner or signing credentials.
- The private cache defaults to `../c2-build-cache` relative to the checkout. Set C2_CACHE to an absolute location outside the repository to override it. The build prints the verified path. Source files and platform checks determine each cache key. Shared tests run on every build. Use `--rebuild` after toolchain changes. Keep each cache private and use one writer at a time.

If using two hosts, copy the entire printed Mac cache subdirectory, including its checksum, into the same relative location under C2_CACHE on the signing host via a trusted channel. Use the same committed sources on both hosts. Checksums detect corruption, so only accept artifacts built on trusted hosts. No keys need to travel to the build machine.

## Sign and verify

Update version names and build numbers for the selected platforms before the build. Use the signing host with the existing C2_TOOLS directory containing rcodesign, c2identity and droid. Keep credentials outside Git. The host needs Bash, Python, OpenSSL with CMS, zip, unzip, shasum and Java. Example for a future combined version using an unused output directory:

```sh
python3 signing/local.py prepare both --tag v2.15.0 --out ../private-215
```

This is local only. It verifies cache hashes, signing identities, app versions, the Mac binary and Android launcher, then creates checksums. For a single app use `android` or `mac`. Keep the private output directory local. Only the ZIP, APK and SHA256SUMS are distributable. Test on hardware before publishing.

## Publish only when requested

Push the verified commit to main. Keep release notes outside the checkout or commit them before preparing. The following command creates a GitHub draft, downloads and compares each asset and publishes only after all checks pass.

```sh
python3 signing/local.py publish ../private-215 --notes ../notes.md
```

A failed upload or comparison can leave a draft. Inspect it before retrying. An existing tag blocks publication. Test the local tooling with `python3 signing/test_local.py`, which simulates the GitHub write operations.

## Optional hosted fallback

Only dispatch a workflow when explicitly needed. The Mac workflow consumes hosted minutes. Prefer building Android locally even if the Mac must use Actions. The manual Release builds workflow supports an explicit platform or the same automatic selection as local planning. Legacy `prepare.sh RUN_ID TAG` signs a successful hosted run in a fresh private directory. The legacy upload workflow is manual only and requires a signed upload branch and an existing draft. Normal releases skip both staging branches entirely.

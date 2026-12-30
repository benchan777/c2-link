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

Run the relevant build on each host. Omit the platform for automatic selection or choose `both` on a host with both toolchains. Explicit platform builds skip GitHub Actions and release lookups. Fetching the pinned KM003C dependency still requires Git access. Auto compares production files to the most recent published release containing each platform within the last 100 stable releases. Missing history triggers a build or a Git error for unreachable commits. Fetch missing history before continuing. Documentation, tests and packaging scripts alone do not require new app versions. Run an explicit build for test or packaging changes.

- Android uses Gradle 9.4.1 and Android SDK 37. Set JAVA_HOME and ANDROID_HOME. Omit `--offline` to populate the dependency cache. Keep GRADLE_USER_HOME between builds. The build checks the Compose reports and screenshots, runs R8 and inspects the optimized APK. Keep the mapping file private.
- The native Mac build uses Apple Silicon and Xcode 26.1.1. Select Xcode through DEVELOPER_DIR. The native checks exercise merges, sync, Bluetooth cancellation and recovery. The build creates an ad hoc ZIP for local signing. A Mac can run this command directly without a GitHub runner or signing credentials.
- The private cache defaults to `../c2-build-cache` relative to the checkout. Set C2_CACHE to an absolute location outside the repository to override it. The build prints the verified path. Source files and platform checks determine each cache key. Shared tests run on every build. Use `--rebuild` after toolchain changes. Keep each cache private and use one writer at a time.

For a two-platform local build, both platform test suites finish before either
pending package starts. Android runs JVM tests without the native task and checks
the reports and Compose images. Release assembly still validates the native
libraries and the optimized APK. With at least four available CPUs the scheduler
runs two platforms concurrently and splits the Gradle and Cargo worker budget.
Set C2_BUILD_JOBS to a positive integer to lower that budget. Values below four
serialize the platforms. The limit is not a process-wide cap on Swift or JVM threads.

Unsigned KM003C products and Cargo dependencies live under C2_CACHE/native by
platform. Set C2_NATIVE_CACHE to an absolute private path to relocate this tree.
The key includes pinned sources, fixtures, lockfiles, build scripts, compiler
versions, target flags and SDK metadata. App-only edits reuse the helper after
checksum verification. Packaging copies it before signing. A checksum mismatch
stops the build. Use a fresh C2_NATIVE_CACHE together with --rebuild to recover
or after replacing tools or an SDK in place. With --rebuild alone, final app
packages are regenerated but eligible native products are still reused. Old key
directories can be retired manually while builds are idle. Never share a writable
native cache with an untrusted job.

If using two hosts, copy the entire printed Mac cache subdirectory, including its checksum, into the same relative location under C2_CACHE on the signing host via a trusted channel. Use the same committed sources on both hosts. Checksums detect corruption, so only accept artifacts built on trusted hosts. No keys need to travel to the build machine.

## Linux to Apple Silicon

Use a private Linux x86-64 workspace. No hosted runner, private key or GitHub token is needed to compile. The cross-build targets arm64 macOS 27.0 with SDK 27.0 by default. The native Xcode path remains available for validation and fallback.

1. Install the signed Swift 6.4.4 Ubuntu 22.04 toolchain and the separate Swift 6.0.3 Ubuntu 22.04 linker from [Swift releases](https://www.swift.org/install/linux/). Verify their signatures and preserve the ld64.lld symlink to lld. Use the linker probe below to check Darwin support.
2. Install the shared build prerequisites above, libssl-dev, zip, unzip and rcodesign 0.29.0 on PATH. Use Rust stable 1.97+ with the Apple Silicon target.
3. Where permitted, privately provision the complete MacOSX27.0.sdk from an authorized installation. Locate it on the Mac with `xcrun --sdk macosx27.0 --show-sdk-path`. Preserve case, permissions and symlinks. Keep the SDK and both toolchains outside the checkout. Use absolute paths without spaces.

```sh
export C2_MAC_SDK_VERSION=27.0
export SWIFT=/opt/swift-6.4.4/usr
export LD64_LLD=/opt/swift-6.0.3/usr/bin/ld64.lld
rustup target add aarch64-apple-darwin
bash mac/linux/host-tests.sh
bash mac/linux/build.sh probe
export SDK=/opt/apple/MacOSX27.0.sdk
bash mac/linux/build.sh check
python3 signing/local.py build mac --rebuild
```

For the Linux fallback set `C2_MAC_SDK_VERSION=26.1`, `SWIFT=/opt/swift-6.2.3/usr` and `SDK=/opt/apple/MacOSX26.1.sdk` together. SDK 27 uses its own Swift shims. SDK 26.1 uses the 6.2.3 toolchain shims. Both keep the macOS 27.0 deployment target. Keep the selected version set through signing. When transferring a native Xcode 26.1.1 build to Linux for signing, select 26.1 on the signing host as well. Cache paths include the SDK version.

Some archives expand the `usr/include/libxml` symlink into a second directory, causing a duplicate libxml2 module error. If the SDK check reports that issue, work only on a private extracted copy. Verify identical directory contents before restoring the link. Leave different trees untouched and obtain a complete SDK instead.

```sh
(
  set -eu
  cd "$SDK/usr/include"
  test ! -L libxml
  test ! -e "$SDK/../libxml-backup"
  diff -qr libxml libxml2/libxml
  mv libxml "$SDK/../libxml-backup"
  ln -s libxml2/libxml libxml
)
python3 mac/linux/verify.py sdk "$SDK"
```

The Linux Swift 6.4 toolchain lacks Xcode’s SwiftUIMacros plugin. For SDK 27 only, the build uses temporary Swift source copies with an alias for the existing SwiftUI.State property wrapper. Keep @State declarations at the start of a line. Native Xcode builds use the original source files.

LLD 17 does not recognize the additional arm64e.x1 architecture in SDK 27. The Linux build generates temporary .tbd files for linking only. Each target list keeps its original non-x1 slices. Exclusive x1 symbol groups cause the build to fail. The compiler uses the original headers and Swift modules. Both the app and the KM003C helper must report the same SDK and minimum OS.

The probe links minimal C and Rust executables with throwaway test inputs. It does not compile the app. The check command requires the real SDK, compiles Objective-C and type-checks SwiftUI with Bridge.h. The module cache is fresh by default. For repeated builds set C2_SWIFT_MODULE_CACHE to an absolute private directory. Caches are separated by target, SDK version and Swift compiler version. Clear the cache if replacing an SDK or toolchain in place. The build uses a temporary SwiftUI re-export overlay for LLD 17 and LLVM compiler-rt availability checks (see mac/linux/LLVM-LICENSE.txt). The KM003C helper is tested on Linux, then cross-compiled separately. Both executables receive ad hoc signatures. The build checks code page hashes, target, SDK version and linked library paths before packaging. Existing local signing and publication commands remain separate.

Before relying on a new cross-build for distribution, verify it on an Apple Silicon Mac. Run `bash signing/mac-checks.sh`, `codesign --verify --deep --strict "C2 Link.app"` and `"C2 Link.app/Contents/MacOS/offline-log" --version`. Check both executables with otool -L and vtool -show-build. Launch from Finder and check SwiftUI, Bluetooth permissions and reconnect, C2 Pro and KM003C USB imports, recording, graph windows, storage and relaunch. Linux tests cannot establish these behaviors.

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

Direct upload is the default. GitHub CLI needs repository Contents read and write access for both `api.github.com` and `uploads.github.com`. If the workspace account can create a draft but the upload host returns 401, configure a personal HTTP secret named `C2_RELEASE_TOKEN` for those two domains. Use a short-lived fine-grained GitHub token scoped to this repository with Contents read and write. Keep credentials out of files, shell history and chat. The publisher uses this override only for the upload subprocess. Normal GitHub CLI authentication remains in effect for all other calls.

A failed upload or comparison leaves a draft. After fixing access, resume using the original preparation folder.

```sh
python3 signing/local.py publish ../private-215 --resume
```

Resume verifies the draft tag, target commit and existing asset digests before uploading missing files. It never overwrites existing assets. Stop and inspect mismatches. An existing tag blocks publication. Every path compares the SHA-256 hashes of all downloaded files with their local originals and checks the GitHub asset digests before publishing. Test the local tooling with `python3 signing/test_local.py`, which simulates GitHub writes.

GitHub Actions is an optional fallback. For an empty draft, stage only the signed packages, TAG and SHA256SUMS as described below. Run stage.yml on the signed upload branch and wait for success. Never run a direct upload and a staging job against the same draft at the same time.

## Cleanup after publication

Use the local publisher for the final step of every release. For a draft already uploaded by the signed asset workflow, wait for stage.yml to finish successfully and use the original preparation folder. For example, for a future release run

```sh
python3 signing/local.py publish ../private-247 --staged
```

This verifies the draft commit and GitHub asset digests against the signed files before publication. Both publication paths check the remote tag before removing generated outputs and signing copies for the released platforms. Run only one build or publish operation at a time. Keep the preparation folder dedicated to the release. Copy any test screenshots or reports you need before publishing.

The publisher keeps signed packages, manifests, the private build cache (including Android mappings), per-platform KM003C checkouts, Cargo targets, Kotlin caches, SDKs and compiler caches. It removes only a clean upload worktree with the matching branch and packages/TAG. When staging, copy only the signed ZIP or APK, SHA256SUMS and TAG. Leave .idsig files in the preparation folder. Modified worktrees and Git branches are retained. Direct GitHub publication bypasses local cleanup.

## Optional Ubuntu workflows

All workflows are manual or reusable. The Mac workflow only runs portable checks on Ubuntu. It never receives an Apple SDK or produces a Mac package. The Release builds workflow stages Android only. Use the local commands above for Mac or combined builds. The legacy signed-asset workflow still requires a signed upload branch and an existing draft.

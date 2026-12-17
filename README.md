# C2 Link

C2 Link monitors the Alientek C2 Pro and imports its USB recordings.

## Mac build test

Run **C2 Link macOS toolchain probe** from GitHub Actions. The job uses Xcode 26.1.1 and the macOS 26.1 SDK to compile a SwiftUI window with Liquid Glass and an Objective-C calculation on Apple Silicon. It links CoreBluetooth and IOKit, verifies the ad hoc signature and checks the ARM64 architecture, deployment target and SDK metadata.

The runner builds for macOS 27.0. Launch, appearance and meter communication require a compatible Mac and physical meter for validation. This initial repository contains only the build test.

#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
xcrun swiftc -parse-as-library mac/ColorTheme.swift tests/ThemeChecks.swift -o "$tmp/theme"
"$tmp/theme"
xcrun swiftc -parse-as-library mac/ReadingText.swift tests/ReadingTextChecks.swift -o "$tmp"/reading-test
"$tmp"/reading-test
xcrun swiftc -parse-as-library mac/ViewerData.swift tests/ViewerChecks.swift -o "$tmp"/viewer-test
"$tmp"/viewer-test
xcrun swiftc -parse-as-library mac/Wire.swift mac/Merge.swift mac/LiveScale.swift mac/Recording.swift tests/MergeChecks.swift -o "$tmp"/merge-test
"$tmp"/merge-test
xcrun swiftc -parse-as-library mac/Wire.swift mac/Sync.swift tests/SyncChecks.swift -o "$tmp"/sync-test
"$tmp"/sync-test
xcrun clang -fno-objc-arc -fblocks -I mac tests/mac_disconnect.m -framework AppKit -framework CoreBluetooth -framework UniformTypeIdentifiers -framework IOKit -o "$tmp"/disconnect-test
"$tmp"/disconnect-test
xcrun clang -fno-objc-arc -I mac tests/mac_checkpoint.m -framework Foundation -o "$tmp"/checkpoint-test
"$tmp"/checkpoint-test

#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
tmp=$(mktemp -d)
export CLANG_MODULE_CACHE_PATH="$tmp/cache" XDG_CACHE_HOME="$tmp/cache"
trap 'rm -rf "$tmp"' EXIT
if [[ -n ${SWIFT:-} ]]; then export PATH="$SWIFT/bin:$PATH"; fi
python3 mac/linux/test_link_sdk.py
swiftc -parse-as-library mac/ColorTheme.swift tests/ThemeChecks.swift -o "$tmp/theme"
"$tmp/theme"
swiftc -parse-as-library mac/MeterPresentation.swift tests/MeterPresentationChecks.swift -o "$tmp/meters"
"$tmp/meters"
swiftc -O -parse-as-library mac/{Performance,CounterNotice}.swift tests/PerformanceChecks.swift -o "$tmp/performance"
"$tmp/performance"
swiftc -parse-as-library mac/CounterNotice.swift tests/CounterChecks.swift -o "$tmp/counters"
"$tmp/counters"
swiftc -parse-as-library mac/ReadingText.swift tests/ReadingTextChecks.swift -o "$tmp/reading"
"$tmp/reading"
swiftc -parse-as-library mac/ViewerData.swift tests/ViewerChecks.swift -o "$tmp/viewer"
"$tmp/viewer"
swiftc -frontend -parse mac/*.swift
swiftc -parse-as-library mac/{Wire,Merge,LiveScale,Recording}.swift tests/MergeChecks.swift -lcrypto -o "$tmp/merge"
"$tmp/merge"
swiftc -parse-as-library mac/{Wire,Merge,LiveScale,Recording,Sync,CsvStore}.swift tests/LibraryChecks.swift -lcrypto -o "$tmp/library"
HOME="$tmp" XDG_CONFIG_HOME="$tmp" "$tmp/library"
swiftc -parse-as-library mac/{Wire,Sync}.swift tests/SyncChecks.swift -lcrypto -o "$tmp/sync"
"$tmp/sync"
rustc --edition=2024 --test km/project.rs -o "$tmp/km"
"$tmp/km"

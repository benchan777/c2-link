#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
if [[ $(uname) == Linux ]]; then
  exec bash linux/build.sh
fi
export MACOSX_DEPLOYMENT_TARGET=27.0
target=arm64-apple-macos27.0
out="build/C2 Link.app/Contents"
bin="$out/MacOS/C2 Link"
mkdir -p "$out/MacOS"
cp Info.plist "$out/"
cp -R Resources "$out/"
bash ../km/build.sh mac
if [[ "${GITHUB_ACTIONS:-}" != true || ! -f build/Core.o ]]; then
  xcrun clang -target "$target" -O2 -fno-objc-arc -fblocks -c app.m -o build/Core.o
fi
if [[ "${GITHUB_ACTIONS:-}" != true || ! -f build/UI.o ]]; then
  xcrun swiftc -parse-as-library -target "$target" -O -whole-module-optimization -module-name C2Link -import-objc-header Bridge.h -c *.swift -o build/UI.o
fi
xcrun swiftc -target "$target" build/UI.o build/Core.o -framework UserNotifications -framework UniformTypeIdentifiers -framework IOKit -framework CoreBluetooth -framework AppKit -o "$bin"
codesign -s - --force "build/C2 Link.app"
codesign --verify --strict --verbose=2 "build/C2 Link.app"
xcrun lipo "$bin" -verify_arch arm64
xcrun vtool -show-build "$bin" | tee build/versions
grep -E 'minos 27\.0' build/versions
otool -L "$bin"
version=$(/usr/libexec/PlistBuddy -c 'Print :CFBundleShortVersionString' Info.plist)
ditto -c -k --keepParent "build/C2 Link.app" "build/C2-Link-Mac-$version.zip"

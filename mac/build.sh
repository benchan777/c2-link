#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
export MACOSX_DEPLOYMENT_TARGET=27.0
target=arm64-apple-macos27.0
out="build/C2 Link.app/Contents"
bin="$out/MacOS/C2 Link"
mkdir -p "$out/MacOS"
cp Info.plist "$out/"
cp -R Resources "$out/"
xcrun clang -target "$target" -O2 -fno-objc-arc -fblocks -c app.m -o build/Core.o
xcrun swiftc -parse-as-library -target "$target" -O -import-objc-header Bridge.h *.swift build/Core.o -framework UniformTypeIdentifiers -framework IOKit -framework CoreBluetooth -framework AppKit -o "$bin"
codesign -s - --force "build/C2 Link.app"
codesign --verify --strict --verbose=2 "build/C2 Link.app"
xcrun lipo "$bin" -verify_arch arm64
xcrun vtool -show-build "$bin" | tee build/versions
grep -E 'minos 27\.0' build/versions
otool -L "$bin"
ditto -c -k --keepParent "build/C2 Link.app" build/C2-Link-Mac-2.3.1.zip

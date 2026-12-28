#!/usr/bin/env bash
# Build only. No GitHub Actions, no private signing identity.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
here=$PWD/linux
: "${SWIFT:?set SWIFT to the Swift toolchain usr directory}" "${LD64_LLD:?set LD64_LLD to the Darwin-capable ld64.lld}"
export SWIFT LD64_LLD PATH="$SWIFT/bin:$PATH"
export MACOSX_DEPLOYMENT_TARGET=27.0
target=arm64-apple-macos$MACOSX_DEPLOYMENT_TARGET
export C2_MAC_SDK_VERSION="${C2_MAC_SDK_VERSION:-27.0}"
case "$C2_MAC_SDK_VERSION" in
  27.0|26.1) ;;
  *) echo "Unsupported macOS SDK version" >&2; exit 1 ;;
esac
unset SDKROOT LD LIBRARY_PATH CPATH C_INCLUDE_PATH CPLUS_INCLUDE_PATH
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
export CLANG_MODULE_CACHE_PATH="$tmp/cache" XDG_CACHE_HOME="$tmp/cache"
if [[ -n ${C2_SWIFT_MODULE_CACHE:-} ]]; then
  [[ $C2_SWIFT_MODULE_CACHE == /* ]] || { echo "Use an absolute module cache path" >&2; exit 1; }
  tool=$("$SWIFT/bin/swiftc" --version | sha256sum | cut -c1-16)
  export CLANG_MODULE_CACHE_PATH="$C2_SWIFT_MODULE_CACHE/$target-$C2_MAC_SDK_VERSION-$tool"
  mkdir -p "$CLANG_MODULE_CACHE_PATH"
fi
"$SWIFT/bin/swiftc" --version
"$SWIFT/bin/clang" --version
"$LD64_LLD" --version
# Some Linux Swift toolchains ship an LLD with Darwin disabled.
printf 'int main(void) {return 0;}\n' | clang -target "$target" -x c -c - -o "$tmp/probe.o"
"$LD64_LLD" -arch arm64 -platform_version macos "$MACOSX_DEPLOYMENT_TARGET" "$C2_MAC_SDK_VERSION" \
  "$tmp/probe.o" -o "$tmp/probe"
if [[ ${1:-} == probe ]]; then
  llvm-objdump --macho --private-headers "$tmp/probe" | grep -A5 LC_BUILD_VERSION
  # Exercise rustc and the actual Cargo linker driver without Apple inputs.
  # This throwaway test library contains no Apple code or framework symbols.
  export SDK="$tmp/probe-sdk"
  mkdir -p "$SDK/usr/lib"
  printf '{"Version":"%s","CanonicalName":"macosx%s","MaximumDeploymentTarget":"%s.99"}\n' "$C2_MAC_SDK_VERSION" "$C2_MAC_SDK_VERSION" "$C2_MAC_SDK_VERSION" > "$SDK/SDKSettings.json"
  "$LD64_LLD" -arch arm64 -platform_version macos 27.0 "$C2_MAC_SDK_VERSION" -dylib \
    -install_name /usr/lib/libSystem.B.dylib -o "$SDK/usr/lib/libSystem.dylib" "$tmp/probe.o"
  SDKROOT="$SDK" rustc --target aarch64-apple-darwin -C linker="$here/darwin-cc.sh" \
    -C panic=abort -O -o "$tmp/rust-probe" - <<'RS'
#![no_std]
#![no_main]
#[no_mangle]
pub extern "C" fn main() -> i32 { 0 }
#[panic_handler]
fn panic(_: &core::panic::PanicInfo) -> ! { loop {} }
RS
  python3 "$here/verify.py" binary "$tmp/rust-probe"
  exit 0
fi
: "${SDK:?set SDK to the complete private macOS SDK}"
export SDK
[[ $SDK == /* && $SWIFT == /* && $LD64_LLD == /* ]] || { echo "Use absolute tool and SDK paths" >&2; exit 1; }
python3 "$here/verify.py" sdk "$SDK"
mkdir -p "$tmp/res/apinotes"
ln -s "$SWIFT/lib/swift/clang" "$tmp/res/clang"
# Swift 6.4 imports Darwin shims from the SDK when this path is absent.
if [[ $C2_MAC_SDK_VERSION == 26.1 ]]; then
  ln -s "$SWIFT/lib/swift/shims" "$tmp/res/shims"
fi
cp "$SDK/usr/include/os.apinotes" "$tmp/res/apinotes/"
cc=(clang -target "$target" -isysroot "$SDK" -O2)
"${cc[@]}" -c "$here/os_version_check.c" -o "$tmp/check.o"
"${cc[@]}" -fno-objc-arc -fblocks -c app.m -o "$tmp/Core.o"
sources=(*.swift)
if [[ $C2_MAC_SDK_VERSION == 27.0 ]]; then
  # Linux lacks the Xcode SwiftUIMacros plugin. Select the actual SwiftUI
  # property wrapper by an unambiguous name in temporary source copies.
  mkdir "$tmp/src"
  for src in "${sources[@]}"; do
    sed -E 's/^([[:space:]]*)@State([[:space:]])/\1@C2State\2/' "$src" > "$tmp/src/$src"
  done
  printf 'import SwiftUI\ntypealias C2State<Value> = SwiftUI.State<Value>\n' > "$tmp/src/StateCompat.swift"
  sources=("$tmp"/src/*.swift)
fi
swift=(swiftc -import-objc-header Bridge.h -resource-dir "$tmp/res" -sdk "$SDK"
  -target "$target" -module-name C2Link -parse-as-library
  -Xfrontend -disable-autolink-framework -Xfrontend SwiftUICore)
if [[ ${1:-} == check ]]; then
  "${swift[@]}" -typecheck "${sources[@]}"
  exit 0
fi
link_sdk="$SDK"
if [[ $C2_MAC_SDK_VERSION == 27.0 ]]; then
  link_sdk="$tmp/link-sdk"
  python3 "$here/link_sdk.py" "$SDK" "$link_sdk"
fi
python3 "$here/overlay.py" "$link_sdk" "$tmp/reexports/SwiftUI.framework/SwiftUI.tbd"
app="$tmp/C2 Link.app"
out="$app/Contents"
mkdir -p "$out/MacOS"
cp Info.plist "$out/"
cp -R Resources "$out/"
export CC_aarch64_apple_darwin="$SWIFT/bin/clang" CXX_aarch64_apple_darwin="$SWIFT/bin/clang++"
export AR_aarch64_apple_darwin="$SWIFT/bin/llvm-ar"
export CFLAGS_aarch64_apple_darwin="-target $target -isysroot $SDK"
export CXXFLAGS_aarch64_apple_darwin="$CFLAGS_aarch64_apple_darwin"
export CARGO_TARGET_AARCH64_APPLE_DARWIN_LINKER="$here/darwin-cc.sh"
export C2_MAC_CONTENTS="$out"
C2_ORIGINAL_SDK="$SDK" SDK="$link_sdk" bash ../km/build.sh mac
"${swift[@]}" -O -whole-module-optimization -c "${sources[@]}" -o "$tmp/UI.o"
# Match the native app imports. LLD 17 cannot resolve all Swift autolinks.
frameworks=()
if [[ $C2_MAC_SDK_VERSION == 27.0 ]]; then
  frameworks+=(-lswiftCoreAudio)
fi
for name in AppKit CFNetwork Charts Combine CoreBluetooth CoreFoundation CoreGraphics \
  CoreTransferable CryptoKit Foundation IOKit Network Security SwiftUI Symbols \
  UniformTypeIdentifiers UserNotifications; do
  frameworks+=(-framework "$name")
done
"$LD64_LLD" -F"$tmp/reexports" -ignore_auto_link -arch arm64 \
  -platform_version macos "$MACOSX_DEPLOYMENT_TARGET" "$C2_MAC_SDK_VERSION" -dead_strip -x -dead_strip_dylibs \
  -syslibroot "$link_sdk" -L"$link_sdk/usr/lib/swift" -rpath /usr/lib/swift -o "$out/MacOS/C2 Link" \
  "$tmp"/{UI,Core,check}.o -lSystem -lobjc -lswiftCore -lswiftObservation -lswift_Concurrency -lswift_Builtin_float \
  -lswiftCoreFoundation -lswiftDarwin -lswiftDispatch -lswiftObjectiveC -lswiftXPC -lswiftIOKit \
  -lswiftos -lswiftUniformTypeIdentifiers -lswiftsimd -lswiftQuartzCore -lswiftMetal \
  -lswiftOSLog -lswiftCoreImage -lswiftSpatial "${frameworks[@]}"

rcodesign sign "$out/MacOS/offline-log"
rcodesign sign "$app"
python3 "$here/verify.py" "$app"
version=$(python3 -c 'import plistlib; print(plistlib.load(open("Info.plist","rb"))["CFBundleShortVersionString"])')
name="C2-Link-Mac-$version.zip"
(cd "$tmp" && zip -qr "$name" "C2 Link.app" && unzip -tq "$name")
mkdir -p build
mv "$tmp/$name" "build/$name"

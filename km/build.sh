#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
work="$PWD/$1/build/km"
python3 km/prepare.py "$work"
export CARGO_TARGET_DIR="$work/target"
rustc --edition=2024 --test km/project.rs -o "$work/check"
"$work/check"
licenses="$work/km003c-rust"
case "$1" in
mac)
  if [[ $(uname) == Linux ]]; then
    : "${C2_MAC_CONTENTS:?use mac/linux/build.sh}" "${SDK:?}"
    # Cargo can otherwise reuse the previous SDK's linked helper.
    export CARGO_TARGET_DIR="$work/target/mac-${C2_MAC_SDK_VERSION:?}"
    rustc -Vv
    cargo -V
    sha256sum "$licenses/Cargo.lock"
    cargo test --locked --manifest-path "$licenses/Cargo.toml" -p km003c-cli --bin offline-log
    export SDKROOT="$SDK"
  fi
  cargo build --locked --manifest-path "$licenses/Cargo.toml" --release -p km003c-cli --bin offline-log --target aarch64-apple-darwin
  dest="${C2_MAC_CONTENTS:-mac/build/C2 Link.app/Contents}"
  cp "$CARGO_TARGET_DIR/aarch64-apple-darwin/release/offline-log" "$dest/MacOS/"
  if [[ $(uname) == Darwin ]]; then
    codesign -s - --force "$dest/MacOS/offline-log"
    "$dest/MacOS/offline-log" --version
  fi
  cp "$licenses"/LICENSE-* "$dest/Resources/"
  ;;
android)
  ndk="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
  if [[ -z "$ndk" ]]; then ndk=$(ls -d "$ANDROID_HOME"/ndk/* | sort -V | tail -1); fi
  case "$(uname)" in Darwin) host=darwin-x86_64;; *) host=linux-x86_64;; esac
  export PATH="$ndk/toolchains/llvm/prebuilt/$host/bin:$PATH"
  for pair in aarch64-linux-android:arm64-v8a x86_64-linux-android:x86_64 armv7-linux-androideabi:armeabi-v7a i686-linux-android:x86; do
    target=${pair%:*}
    dir=android/build/km/libs/${pair#*:}
    mkdir -p "$dir"
    linker=${target/armv7-/armv7a-}33-clang
    export RUSTFLAGS="-C linker=$linker -C link-arg=-Wl,-z,max-page-size=16384"
    cargo build --locked --manifest-path "$work/android/native/Cargo.toml" --target "$target" --release
    cp "$CARGO_TARGET_DIR/$target/release/libkmphone.so" "$dir/"
  done
  mkdir -p android/build/km/assets
  cp "$licenses"/LICENSE-* android/build/km/assets/
  ;;
esac

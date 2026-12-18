#!/usr/bin/env bash
# Cargo linker driver for a standalone Rust binary built on Linux.
set -euo pipefail
: "${SDK:?}" "${SWIFT:?}" "${LD64_LLD:?}" "${MACOSX_DEPLOYMENT_TARGET:?}"
exec "$SWIFT/bin/clang" -target "arm64-apple-macos$MACOSX_DEPLOYMENT_TARGET" \
  -isysroot "$SDK" --ld-path="$LD64_LLD" -mlinker-version=711 -nostdlib "$@" -lSystem

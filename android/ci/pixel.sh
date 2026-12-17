#!/usr/bin/env bash
set -euo pipefail
avd="$ANDROID_AVD_HOME/Pixel.avd"
image="system-images;android-37.0;google_apis;x86_64"
mkdir -p "$ANDROID_AVD_HOME"
sudo chown "$USER" /dev/kvm
adb start-server
boot() {
  emulator -avd Pixel -no-window -no-snapshot-save -no-audio -no-boot-anim -gpu swiftshader \
    -partition-size 2048 -camera-back none -camera-front none -memory 3072 "$@" >"$RUNNER_TEMP/emulator.log" 2>&1 &
  pid=$!
  local until=$((SECONDS+$limit))
  while kill -0 "$pid" && ((SECONDS < until)); do
    if timeout 5 adb shell 'test "$(getprop sys.boot_completed)" = 1 && pm path android' 2>/dev/null | grep -q package:; then
      adb shell input keyevent 82 || return 1
      return 0
    fi
    sleep 1
  done
  tail -35 "$RUNNER_TEMP/emulator.log"
  kill "$pid" 2>/dev/null || true
  wait "$pid" || true
  return 1
}
if [[ -s "$ANDROID_AVD_HOME/Pixel.ini" && -s "$avd/snapshots/clean/snapshot.pb" ]]; then
  limit=90
  if boot -snapshot clean; then
    grep -i snapshot "$RUNNER_TEMP/emulator.log" | tail -6 || true
    exit 0
  fi
  echo "::warning::Quick boot unavailable, retrying from fresh data"
fi
for attempt in 1 2; do
  echo no | avdmanager create avd --force -n Pixel -k "$image" -p "$avd" -d pixel_6
  sed -i '/^disk.dataPartition.size/d' "$avd/config.ini"
  echo "disk.dataPartition.size=2G" >> "$avd/config.ini"
  printf 'avd.ini.encoding=UTF-8\npath=%s\ntarget=android-37.0\n' "$avd" > "$ANDROID_AVD_HOME/Pixel.ini"
  limit=210
  if boot -no-snapshot-load -wipe-data; then break; fi
  if ((attempt==2)); then exit 1; fi
done
# Save only clean OS state. Neither the test runner nor C2 Link is installed.
adb shell 'for key in window_animation_scale transition_animation_scale animator_duration_scale; do settings put global "$key" 0; done'
if [[ -z ${1:-} ]] && adb emu avd snapshot save clean | grep -q '^OK' && test -s "$avd/snapshots/clean/snapshot.pb"; then
  adb emu kill
  wait "$pid" || true
  echo 'saved=true' >> "$GITHUB_OUTPUT"
elif [[ -z ${1:-} ]]; then
  echo "::warning::Snapshot unavailable, continuing with the cold boot"
fi

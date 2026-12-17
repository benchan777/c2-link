#!/usr/bin/env bash
set -euo pipefail
out="$RUNNER_TEMP/c2check"
signer=$(find "$ANDROID_HOME/build-tools" -name apksigner | sort -V | tail -1)
[[ "$BUILD_ID" =~ ^[0-9]+$ ]]
trap 'adb logcat -b crash -d | tail -60' EXIT
adb shell "svc power stayon true; input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard"
# System broadcasts can remain pending indefinitely. Wait for the foreground
# launcher instead. The app's own controls are checked by instrumentation.
timeout 45 adb shell 'until dumpsys window | grep -Ei "mCurrentFocus=.*launcher" >/dev/null; do sleep 1; done' || echo "::warning::Launcher focus timeout, continuing to explicit app checks"
adb root
timeout 40 adb wait-for-device
adb shell 'for key in window_animation_scale transition_animation_scale animator_duration_scale; do settings put global "$key" 0; done'
install_apk() {
  local file=$1
  if ! adb install --no-incremental -g "$file" >"$out/install" 2>&1; then
    cat "$out/install"
    grep -Eqi 'device offline|transport error|device not found|broken pipe' "$out/install" || exit 1
    timeout 30 adb wait-for-device
    adb install --no-incremental -r -g "$file"
  fi
}
install_apk "$out/runner.apk"
for attempt in {1..100}; do
  if gh run download "$BUILD_ID" -R "$GITHUB_REPOSITORY" -n android -D "$out/apk-$attempt" 2>/dev/null; then
    apk=("$out/apk-$attempt"/*unsigned.apk)
    break
  fi
  if gh api "repos/$GITHUB_REPOSITORY/actions/runs/$BUILD_ID/jobs" --jq '.jobs[] | select(.name=="android / build") | .conclusion' | grep -Eq 'failure|cancelled|timed_out'; then exit 1; fi
  sleep 4
done
"$signer" sign --ks "$out/test.p12" --ks-pass pass:android --out "$out/test.apk" "${apk[@]}"
"$signer" verify "$out/test.apk"
install_apk "$out/test.apk"
python3 - <<'PY' > "$out/sample.csv"
print("Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)")
for i in range(601):
    print(f"5,1,5,5,{5*i/3600:.6f},{i/3600:.6f},{i*1000}")
PY
dir=/data/user/0/app.c2link.monitor/files/logs
owner=$(adb shell stat -c %u /data/user/0/app.c2link.monitor | tr -d '\r')
adb shell mkdir -p "$dir"
adb push "$out/sample.csv" "$dir/C2-Recording-20261216-230326-029.csv"
adb shell chown -R "$owner:$owner" "$dir"
adb shell restorecon -R "$dir"
mkdir -p screens
adb shell 'svc power stayon true; input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; settings put system screen_off_timeout 1800000'
adb shell am start -W -n app.c2link.monitor/.Home
timeout 240 adb shell am instrument -w app.c2link.check/.Smoke | tee "$out/result"
if ! grep -q 'checks=passed' "$out/result"; then
  adb logcat -d -s C2Smoke
  adb shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp' || true
  adb exec-out screencap -p >screens/failure.png
fi
adb pull /data/user/0/app.c2link.check/files/. screens || true
grep -q 'INSTRUMENTATION_RESULT: checks=passed' "$out/result"
grep -q 'INSTRUMENTATION_CODE: -1' "$out/result"
for name in monitor drawer compact selected expanded viewer landscape usb larger tablet; do
  test -s "screens/$name.png"
done
adb shell pidof app.c2link.monitor

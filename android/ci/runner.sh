#!/usr/bin/env bash
set -euo pipefail
sdk=${ANDROID_HOME:?}
tools=$(find "$sdk/build-tools" -name apksigner | sort -V | tail -1)
export PATH="$(dirname "$tools"):$PATH"
api=$(find "$sdk/platforms" -name android.jar | sort -V | tail -1)
out=${RUNNER_TEMP:?}/c2check
mkdir -p "$out"/{classes,dex}
if [[ ! -s "$out/aligned.apk" ]]; then
javac -source 8 -target 8 -bootclasspath "$api" -d "$out/classes" android/ci/Smoke.java
d8 --min-api 33 --lib "$api" --output "$out/dex" "$out"/classes/app/c2link/check/*.class
aapt2 link -I "$api" --manifest android/ci/AndroidManifest.xml -o "$out/base.apk"
(cd "$out/dex"; zip -q -0 ../base.apk classes.dex)
zipalign -f 4 "$out/base.apk" "$out/aligned.apk"
fi
keytool -genkeypair -keystore "$out/test.p12" -alias test -dname 'CN=Ephemeral CI Test' -keyalg RSA -storepass android -validity 1
apksigner sign --ks "$out/test.p12" --ks-pass pass:android --out "$out/runner.apk" "$out/aligned.apk"

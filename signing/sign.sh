#!/usr/bin/env bash
# Run on the signing host, in an empty private output directory.
set -euo pipefail
umask 077
root=$(cd "$(dirname "$0")/.." && pwd)
tools=${C2_TOOLS:-$(dirname "$root")}
test -d packages
for file in "$@"; do
  case "$file" in
    */C2-Link-Mac-*.zip)
      cp "$file" mac.zip
      unzip -q mac.zip 'C2 Link.app/*'
      key="$tools/c2identity"
      "$tools/rcodesign" sign --timestamp-url none --pem-file "$key/release.crt" --pem-file <(openssl pkey -in "$key/encrypted.key" -passin file:"$key/password") 'C2 Link.app'
      zip -qr "packages/${file##*/}" 'C2 Link.app'
      python3 "$root/signing/verify.py" "packages/${file##*/}"
      ;;
    */*unsigned.apk)
      cp "$file" unsigned.apk
      droid="$tools/droid"
      signer="$droid/android-15/apksigner"
      version=$(sed -n 's/.*versionName "\([^"]*\)".*/\1/p' "$root/android/build.gradle")
      apk="packages/C2-Link-Android-$version.apk"
      "$signer" sign --ks "$droid/private/key.p12" --ks-pass file:"$droid/private/pass" --out "$apk" unsigned.apk
      "$signer" verify --print-certs "$apk" | tee signing.txt
      grep -q 31a1c10453aeed8534e7d8e6ba673b387eef75b6a1a92c98ed04555a7f5d1b80 signing.txt
      "$droid/android-15/aapt" dump badging "$apk" >badging
      version_code=$(awk '$1=="versionCode"{print $2}' "$root/android/build.gradle")
      grep -F "versionCode='$version_code' versionName='$version'" badging
      PATH="$droid/android-15:$PATH" python3 "$root/android/ci/verify.py" "$apk"
      ;;
    *) exit 1 ;;
  esac
done
cd packages
shopt -s nullglob
assets=(*.zip *.apk)
test "${#assets[@]}" -gt 0
shasum -a 256 "${assets[@]}" >SHA256SUMS
shasum -a 256 -c SHA256SUMS

#!/usr/bin/env bash
# Run on the signing host, in an empty private output directory.
set -euo pipefail
umask 077
root=$(cd "$(dirname "$0")/.." && pwd)
tools=${C2_TOOLS:-$(dirname "$root")}
run=${1:?Release builds run ID}
tag=${2:?Draft tag}
[[ $run =~ ^[0-9]+$ && $tag =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]
[[ ! -e packages && ! -e 'C2 Link.app' ]]
source_sha=$(git -C "$root" rev-parse HEAD)
repo=benchan777/c2-link
test "$(gh run view "$run" -R "$repo" --json headSha,conclusion,workflowName --jq '[.headSha,.conclusion,.workflowName]|join(" ")')" = "$source_sha success Release builds"
git -C "$root" fetch origin "staging-$run"
commit=$(git -C "$root" rev-parse FETCH_HEAD)
test "$(git -C "$root" log -1 --format=%s "$commit")" = "Stage builds from $source_sha"
mkdir packages
echo "$tag" >packages/TAG
while read -r file; do
  case "$file" in
    incoming/mac/C2-Link-Mac-*.zip)
      git -C "$root" show "$commit:$file" >mac.zip
      unzip -q mac.zip 'C2 Link.app/*'
      key="$tools/c2identity"
      "$tools/rcodesign" sign --timestamp-url none --pem-file "$key/release.crt" --pem-file <(openssl pkey -in "$key/encrypted.key" -passin file:"$key/password") 'C2 Link.app'
      zip -qr "packages/${file##*/}" 'C2 Link.app'
      python3 "$root/signing/verify.py" "packages/${file##*/}"
      ;;
    incoming/android/*unsigned.apk)
      git -C "$root" show "$commit:$file" >unsigned.apk
      droid="$tools/droid"
      signer="$droid/android-15/apksigner"
      version=$(sed -n 's/.*versionName "\([^"]*\)".*/\1/p' "$root/android/build.gradle")
      apk="packages/C2-Link-Android-$version.apk"
      "$signer" sign --ks "$droid/private/key.p12" --ks-pass file:"$droid/private/pass" --out "$apk" unsigned.apk
      "$signer" verify --print-certs "$apk" | tee signing.txt
      grep -q 31a1c10453aeed8534e7d8e6ba673b387eef75b6a1a92c98ed04555a7f5d1b80 signing.txt
      "$droid/android-15/aapt" dump badging "$apk" >badging
      grep -F "versionName='$version'" badging
      ;;
    *) exit 1 ;;
  esac
done < <(git -C "$root" ls-tree -r --name-only "$commit")
cd packages
shopt -s nullglob
assets=(*.zip *.apk)
test "${#assets[@]}" -gt 0
sha256sum "${assets[@]}" >SHA256SUMS
sha256sum -c SHA256SUMS

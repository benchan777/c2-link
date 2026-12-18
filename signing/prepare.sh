#!/usr/bin/env bash
# Run on the signing host, in an empty private output directory.
set -euo pipefail
umask 077
root=$(cd "$(dirname "$0")/.." && pwd)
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
mkdir incoming
while read -r file; do
  case "$file" in
    incoming/mac/C2-Link-Mac-*.zip|incoming/android/*unsigned.apk)
      git -C "$root" show "$commit:$file" >"incoming/${file##*/}" ;;
    *) exit 1 ;;
  esac
done < <(git -C "$root" ls-tree -r --name-only "$commit")
bash "$root/signing/sign.sh" incoming/*

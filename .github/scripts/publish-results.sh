#!/usr/bin/env bash
# Usage: publish-results.sh <source-dir> <dest-subdir>
# Pushes CI outputs to the orphan branch `ci-results` so they can be read without artifact downloads.
# Only public market data and PAN-masked probe output may be passed here.
set -euo pipefail
src="$1"; dest="$2"
tmp="$(mktemp -d)"
git config --global user.name "ipoedge-ci"
git config --global user.email "ipoedge-ci@users.noreply.github.com"
if git ls-remote --exit-code --heads origin ci-results >/dev/null 2>&1; then
  git clone --depth 1 --branch ci-results "https://x-access-token:${GITHUB_TOKEN}@github.com/${GITHUB_REPOSITORY}.git" "$tmp"
else
  git init -q -b ci-results "$tmp"
  git -C "$tmp" remote add origin "https://x-access-token:${GITHUB_TOKEN}@github.com/${GITHUB_REPOSITORY}.git"
fi
rm -rf "${tmp:?}/${dest}"
mkdir -p "$tmp/$dest"
cp -r "$src"/. "$tmp/$dest/"
date -u +%Y-%m-%dT%H:%M:%SZ > "$tmp/$dest/RUN_AT.txt"
git -C "$tmp" add -A
git -C "$tmp" commit -q -m "ci results: $dest ($GITHUB_RUN_ID)" || { echo "nothing to publish"; exit 0; }
for i in 1 2 3 4 5; do
  if git -C "$tmp" push -q origin ci-results; then exit 0; fi
  sleep $((i*3)); git -C "$tmp" pull -q --rebase origin ci-results || true
done
echo "publish failed"; exit 1

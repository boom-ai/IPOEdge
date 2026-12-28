#!/usr/bin/env bash
# Refresh IPO data and publish it to the `data` branch (always a single commit, so the repo does not grow).
set -uo pipefail
root="$PWD"; dir="$(mktemp -d)"
url="https://x-access-token:${GH_TOKEN}@github.com/${GITHUB_REPOSITORY}.git"
if git ls-remote --exit-code --heads "$url" data >/dev/null 2>&1; then
  git clone -q --depth 1 --branch data "$url" "$dir" || exit 1
else
  git init -q -b data "$dir" && git -C "$dir" remote add origin "$url"
fi
git -C "$dir" config user.name "ipoedge-ci"
git -C "$dir" config user.email "ipoedge-ci@users.noreply.github.com"

refresh() {
  (cd "$root/worker" && npx tsx scripts/publish.ts "$dir") || return 1
  git -C "$dir" checkout -q --orphan next && git -C "$dir" add -A \
    && git -C "$dir" commit -q -m "IPO data $(date -u +%Y-%m-%dT%H:%MZ)" \
    && git -C "$dir" branch -M data && git -C "$dir" push -q --force origin data && echo "pushed"
}
in_hours() { local h d; h=$(date -u +%-H); d=$(date -u +%u); [ "$d" -le 5 ] && [ "$h" -ge 3 ] && [ "$h" -lt 14 ]; }

refresh; status=$?
[ "${ONCE:-}" = "true" ] && exit $status
end=$((SECONDS + 3 * 3600))
while in_hours && [ $SECONDS -lt $end ]; do
  sleep 900
  refresh; status=$?
done
exit $status

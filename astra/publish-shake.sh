#!/usr/bin/env bash
# Promote one previously tested immutable artifact. This job never rebuilds.
set -euo pipefail
readonly repo=slearn957-design/Glowmotion-1.01 branch=glowmotion-astra-1.0
readonly tag=astra-1.5-build-3 file=Glowmotion.Astra.1.5.Build.3.apk
readonly cutoff=$(date -u -d '2027-01-02 20:30:00' +%s)
window(){
    local now
    now=$(date -u +%s)
    (( now >= $(date -u -d '2027-01-02 14:30:00' +%s) && now < cutoff - $1 )) || {
        echo 'Outside authorized upload window or too little time for verification.' >&2
        exit 1
    }
}
current(){
    [[ "$(gh api "repos/$repo/branches/$branch" --jq .commit.sha)" == "$GITHUB_SHA" ]]
}
[[ "$GITHUB_REPOSITORY" == "$repo" && "$GITHUB_REF" == "refs/heads/$branch" ]]
[[ "$GITHUB_EVENT_NAME" == push ]]
[[ "$(git log -1 --pretty=%B)" == 'Publish verified Glowmotion Astra 1.5 Build 3' ]]
[[ "$(git diff --name-only HEAD^ HEAD)" == astra/VERIFY ]]
[[ "$(git show HEAD^:astra/VERIFY | head -1)" == 'Astra 1.5 / effects' ]]
[[ "$(head -1 astra/VERIFY)" == 'Astra 1.5 / publish' ]]
sha=$(git rev-parse HEAD^)
run=$(sed -n '2p' astra/VERIFY)
digest=$(sed -n '3p' astra/VERIFY)
[[ "$run" =~ ^[0-9]+$ && "$digest" =~ ^[a-f0-9]{64}$ ]]
window 300
current
gh api "repos/$repo/actions/runs/$run" |
    jq -e --arg sha "$sha" --arg branch "$branch" --arg repo "$repo" '
      .status=="completed" and .conclusion=="success" and .event=="push" and
      .path==".github/workflows/glowmotion-astra.yml" and .head_sha==$sha and
      .head_repository.full_name==$repo and .head_branch==$branch' >/dev/null
gh run download "$run" -R "$repo" --name "tested-build-3-$sha" --dir tested
cd tested
[[ "$(cat commit)" == "$sha" && "$(cat digest)" == "$digest" ]]
for suite in effects export selection overlap reverse camera photo; do
    [[ "$(cat "astra-$suite.passed")" == "$digest" ]]
done
echo "$digest  $file" | sha256sum -c -
signer=$(cat signer)
[[ "$signer" =~ ^[0-9a-f]{64}$ ]]
note="ARM64 · 1.5.48 · Android 15 emulator tested. Select a video or photo and choose Effects, then a shake to place its time range. With no selection, add a standalone shake and use Edit, Trim or Layers. SHA-256 $digest."
for n in 1 2; do
    if [[ "$signer" != "$(cat "signer-$n")" ]]; then
        note+=" Different signer from Build $n. Keep that installation and its projects intact. Test on a separate device."
    fi
done
latest=$(gh api "repos/$repo/releases/latest" --jq .id)
tags=$(gh api "repos/$repo/git/matching-refs/tags/$tag" --jq '.[].ref')
releases=$(gh api --paginate "repos/$repo/releases?per_page=100" --jq '.[].tag_name')
if grep -Fxq "refs/tags/$tag" <<<"$tags" || grep -Fxq "$tag" <<<"$releases"; then
    echo 'Existing release or tag. Leaving it unchanged.' >&2
    exit 1
fi
current
window 240
timeout 120 gh release create "$tag" "$file" -R "$repo" --target "$sha" --draft --prerelease \
  --latest=false --title 'Glowmotion Astra 1.5 Build 3' --notes "$note"
id=$(gh api --paginate "repos/$repo/releases?per_page=100" --jq '.[] | select(.tag_name=="astra-1.5-build-3" and .draft) | .id')
[[ "$id" =~ ^[0-9]+$ ]]
gh api "repos/$repo/releases/$id" | jq -e --arg d "sha256:$digest" --arg f "$file" --arg sha "$sha" '
  .draft and .prerelease and .target_commitish==$sha and (.assets|length==1) and
  .assets[0].name==$f and .assets[0].digest==$d and .assets[0].state=="uploaded"' >/dev/null
current
window 180
timeout 30 gh api --method PATCH "repos/$repo/releases/$id" -F draft=false -F prerelease=true -f make_latest=false --silent
link=$(gh api "repos/$repo/releases/tags/$tag" | jq -er --arg d "sha256:$digest" '
  select(.prerelease and (.draft|not) and .assets[0].digest==$d and
  .published_at < "2027-01-02T20:30:00Z") | .assets[0].browser_download_url')
[[ "$link" == "https://github.com/$repo/releases/download/$tag/$file" ]]
[[ "$(gh api "repos/$repo/commits/$tag" --jq .sha)" == "$sha" ]]
[[ "$(gh api "repos/$repo/releases/latest" --jq .id)" == "$latest" ]]
curl -fsSL --max-time 85 --retry 2 --retry-all-errors --retry-max-time 120 "$link" -o "$RUNNER_TEMP/public.apk"
echo "$digest  $RUNNER_TEMP/public.apk" | sha256sum -c -
echo "$link"
gh release view "$tag" -R "$repo" --json url --jq .url

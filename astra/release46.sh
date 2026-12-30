#!/usr/bin/env bash
# One tested prerelease. No APK is sent to GitHub until the time checks
# succeed. The signing key stays in the build job's temporary directory.
set -euo pipefail
readonly tag=astra-1.5-b46
readonly file=Glowmotion.Astra.1.5.b46.apk
readonly from=$(date -u -d '2026-12-30 08:00:00 UTC' +%s)
readonly until_time=$(date -u -d '2026-12-30 08:30:00 UTC' +%s)
readonly b45=c3f7ba184f57527a24257304dcb4ebfea0280abfd53fc37cb1712da6d56d7962
within_window() {
    [[ "$1" -ge "$from" && "$1" -lt "$until_time" ]]
}
if [[ "${1:-}" = check-window ]]; then
    ! within_window "$((from-1))" || exit 1
    within_window "$from"
    within_window "$((until_time-1))"
    ! within_window "$until_time" || exit 1
    echo 'Publication window boundary tests passed'
    exit 0
fi
[[ "$GITHUB_REPOSITORY" == slearn957-design/Glowmotion-1.01 ]]
[[ "$GITHUB_REF" == refs/heads/glowmotion-astra-1.0 ]]
[[ "$GITHUB_EVENT_NAME" == push ]]
[[ "$(cat astra/RELEASE)" == "$tag" ]]
[[ "$(head -n1 astra/VERIFY)" == "Astra 1.5 / complete" ]]
[[ "$(git rev-parse HEAD)" == "$GITHUB_SHA" ]]
[[ "$(git log -1 --pretty=%s)" == "Verify Astra 1.5 B46 for timed publication" ]]
# Leave any emergency cleanup or recovery to a human. Never overwrite a tag,
# an existing release, a draft, or a previous asset, even on a rerun.

verify_head() {
    local head releases tags
    head=$(gh api "repos/$GITHUB_REPOSITORY/branches/glowmotion-astra-1.0" --jq .commit.sha)
    [[ "$head" == "$GITHUB_SHA" ]]
    releases=$(gh api --paginate "repos/$GITHUB_REPOSITORY/releases?per_page=100" --jq '.[].tag_name')
    tags=$(gh api "repos/$GITHUB_REPOSITORY/git/matching-refs/tags/$tag" --jq '.[].ref')
    if grep -Fxq "$tag" <<<"$releases" || grep -Fxq "refs/tags/$tag" <<<"$tags"; then
        echo 'A tag or release already exists. Leaving it unchanged.'
        exit 1
    fi
}
case "$1" in
  stage)
    now=$(date -u +%s)
    [[ "$now" -ge $((from-1800)) && "$now" -lt "$until_time" ]]
    verify_head
    apk="out/Glowmotion Astra 1.5.apk"
    digest=$(sha256sum "$apk" | cut -d' ' -f1)
    [[ "$digest" == "$(cat "$RUNNER_TEMP/astra-built.sha256")" ]]
    for suite in export overlap reverse movie rows photo camera media playback ownership turn; do
        [[ "$(cat "$RUNNER_TEMP/astra-${suite}.passed")" == "$digest" ]]
    done
    signer=$("$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --print-certs "$apk" |
        awk '/Signer #1 certificate SHA-256 digest:/{print $NF}')
    [[ "$signer" =~ ^[a-f0-9]{64}$ ]]
    echo "signer=$signer" >> "$GITHUB_OUTPUT"
    echo "digest=$digest" >> "$GITHUB_OUTPUT"
    mkdir -p tested
    cp "$apk" "tested/$file"
    while (( $(date -u +%s) < from )); do sleep 10; done
    verify_head
    within_window "$(date -u +%s)"
    (( until_time-$(date -u +%s)>90 ))
    echo "ready=true" >> "$GITHUB_OUTPUT"
    ;;
  publish)
    within_window "$(date -u +%s)"
    [[ "$SIGNER" =~ ^[a-f0-9]{64}$ && "$DIGEST" =~ ^[a-f0-9]{64}$ ]]
    echo "$DIGEST  tested/$file" | sha256sum --check -
    notes="ARM64 Android prerelease, 1.5.46. Tested with the Android 15 emulator. SHA-256 $DIGEST."
    if [[ "$SIGNER" != "$b45" ]]; then
        notes="This development build has a different certificate from B45. It cannot update that installation in place. Keep B45 installed to protect local projects. Use another device for testing. $notes"
    fi
    verify_head
    within_window "$(date -u +%s)"
    latest=$(gh api "repos/$GITHUB_REPOSITORY/releases/latest" --jq .id)
    [[ "$latest" =~ ^[0-9]+$ ]]
    now=$(date -u +%s)
    within_window "$now"
    # A slow upload can never make a draft public on its own.
    (( until_time-now>45 ))
    timeout "$((until_time-now-25))" gh release create "$tag" "tested/$file" --repo "$GITHUB_REPOSITORY" --target "$GITHUB_SHA" \
      --draft --prerelease --latest=false --title 'Glowmotion Astra 1.5 · Build 46' --notes "$notes"
    draft=$(gh api --paginate "repos/$GITHUB_REPOSITORY/releases?per_page=100" --jq       '.[] | select(.tag_name == "astra-1.5-b46" and .draft) | .id')
    [[ "$draft" =~ ^[0-9]+$ ]]
    candidate=$(gh api "repos/$GITHUB_REPOSITORY/releases/$draft")
    jq -e --arg name "$file" --arg digest "sha256:$DIGEST" --arg target "$GITHUB_SHA" \
      '.draft and .prerelease and .target_commitish==$target and (.assets|length==1) and
       .assets[0].name==$name and .assets[0].state=="uploaded" and .assets[0].digest==$digest' <<<"$candidate" >/dev/null
    [[ "$(gh api "repos/$GITHUB_REPOSITORY/branches/glowmotion-astra-1.0" --jq .commit.sha)" == "$GITHUB_SHA" ]]
    existing_tags=$(gh api "repos/$GITHUB_REPOSITORY/git/matching-refs/tags/$tag" --jq '.[].ref')
    [[ -z "$existing_tags" ]]
    now=$(date -u +%s)
    within_window "$now"
    (( until_time-now>25 ))
    timeout 15s gh api --method PATCH "repos/$GITHUB_REPOSITORY/releases/$draft" \
      -F draft=false -F prerelease=true -f make_latest=false --silent
    metadata=$(gh api "repos/$GITHUB_REPOSITORY/releases/tags/$tag")
    jq -e --arg name "$file" --arg digest "sha256:$DIGEST" \
       '.prerelease and (.draft|not) and (.assets|length==1) and .assets[0].name==$name and
        .assets[0].state=="uploaded" and .assets[0].digest==$digest' <<<"$metadata" >/dev/null
    [[ "$(gh api "repos/$GITHUB_REPOSITORY/commits/$tag" --jq .sha)" == "$GITHUB_SHA" ]]
    [[ "$(gh api "repos/$GITHUB_REPOSITORY/releases/latest" --jq .id)" == "$latest" ]]
    url=$(jq -r '.assets[0].browser_download_url' <<<"$metadata")
    [[ "$url" == "https://github.com/$GITHUB_REPOSITORY/releases/download/$tag/$file" ]]
    published=$(date -u -d "$(jq -r '.published_at' <<<"$metadata")" +%s)
    within_window "$published"
    curl --retry 4 -fsSL "$url" -o "$RUNNER_TEMP/verified.apk"
    echo "$DIGEST  $RUNNER_TEMP/verified.apk" | sha256sum --check -
    echo "$url"
    ;;
  *) exit 2 ;;
esac

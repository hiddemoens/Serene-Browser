#!/usr/bin/env bash
set -euo pipefail

case "$PLAY_TRACK" in
  internal|alpha) ;;
  *) echo "Unsupported Play testing track: $PLAY_TRACK" >&2; exit 1 ;;
esac
: "${PLAY_ACCESS_TOKEN:?Missing Google Play access token}"

bundle="play-bundle/Serene-Browser-Play-v$SERENE_VERSION_NAME-$SERENE_VERSION_CODE.aab"
[[ -s "$bundle" ]]
application=androidpublisher/v3/applications/org.serene.android
play_api="https://androidpublisher.googleapis.com/$application"
play_upload="https://androidpublisher.googleapis.com/upload/$application"

request() {
  local operation=$1
  local method=$2
  shift 2
  local -a retry_options=()
  local response
  case "$method" in
    GET|PATCH) retry_options=(--retry 3 --retry-max-time 60) ;;
  esac
  response=$(mktemp) || return 1
  if ! curl --fail-with-body --silent --show-error --request "$method" \
      "${retry_options[@]}" --output "$response" \
      --header "Authorization: Bearer $PLAY_ACCESS_TOKEN" "$@"; then
    printf 'Google Play request failed while attempting to %s.\n' "$operation" >&2
    cat "$response" >&2
    rm -f "$response"
    return 1
  fi
  cat "$response"
  rm -f "$response"
}

edit_id=$(request 'create an edit' POST --header 'Content-Type: application/json' \
  --data '{}' "$play_api/edits" | jq -er '.id')
edit="$play_api/edits/$edit_id"

discard_edit() {
  request 'discard the edit' DELETE "$edit" >/dev/null || true
}
trap discard_edit EXIT

track=$(request "read the $PLAY_TRACK track" GET "$edit/tracks/$PLAY_TRACK")
if ! jq -e 'all(.releases[]?; .status == "completed")' <<< "$track" >/dev/null; then
  echo "Play track $PLAY_TRACK has an unfinished release. Resolve it in Play Console before uploading." >&2
  exit 1
fi
current_code=$(jq -er '[.releases[]?.versionCodes[]? | tonumber] | max // 0' <<< "$track")
if (( SERENE_VERSION_CODE <= current_code )); then
  echo "Version code $SERENE_VERSION_CODE must be newer than $current_code on track $PLAY_TRACK." >&2
  exit 1
fi

uploaded_code=$(request 'upload the bundle' POST --header 'Content-Type: application/octet-stream' \
  --data-binary "@$bundle" "$play_upload/edits/$edit_id/bundles?uploadType=media" | jq -er '.versionCode')
if [[ "$uploaded_code" != "$SERENE_VERSION_CODE" ]]; then
  echo "Google Play reported version code $uploaded_code, expected $SERENE_VERSION_CODE." >&2
  exit 1
fi

release=$(jq -n --arg track "$PLAY_TRACK" --arg name "$SERENE_VERSION_NAME ($SERENE_VERSION_CODE)" \
  --arg code "$uploaded_code" \
  '{track: $track, releases: [{name: $name, versionCodes: [$code], status: "completed"}]}')
request "update the $PLAY_TRACK track" PATCH --header 'Content-Type: application/json' --data "$release" \
  "$edit/tracks/$PLAY_TRACK" >/dev/null
request 'validate the edit' POST "$edit:validate" >/dev/null
request 'commit the edit' POST "$edit:commit?changesInReviewBehavior=ERROR_IF_IN_REVIEW" >/dev/null
trap - EXIT

echo "Submitted Serene $SERENE_VERSION_NAME ($uploaded_code) to Google Play track $PLAY_TRACK."

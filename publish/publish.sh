#!/usr/bin/env bash
# Publish the prepared DNS Console repository and its v2.0.0 release.
#
# Requires: GITHUB_TOKEN (fine-grained or classic PAT with `repo` scope).
# Optional: GITHUB_OWNER (defaults to the token's own account), GITHUB_REPO.
#
# The token is never written to .git/config, never passed in argv, and never
# echoed. Usage:  GITHUB_TOKEN=... ./publish.sh
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
SRC="$HERE/dns-tester-android"
APK="$HERE/dns-console-2.0.0.apk"
NOTES="$HERE/RELEASE_NOTES_v2.0.0.md"
TAG="v2.0.0"
RELEASE_NAME="DNS Console 2.0.0"
REPO="${GITHUB_REPO:-dns-console-android}"
DESCRIPTION="Native Android DNS benchmark: resolver latency, jitter and failure rates against real services. No WebView, no embedded Python."

: "${GITHUB_TOKEN:?set GITHUB_TOKEN to a token with repo scope}"
[ -d "$SRC/.git" ] || { echo "missing prepared repo at $SRC" >&2; exit 1; }
[ -f "$APK" ] || { echo "missing APK at $APK" >&2; exit 1; }
[ -f "$NOTES" ] || { echo "missing release notes at $NOTES" >&2; exit 1; }

API="https://api.github.com"
AUTH=(-H "Authorization: Bearer $GITHUB_TOKEN" -H "Accept: application/vnd.github+json" -H "X-GitHub-Api-Version: 2022-11-28")

json() { python3 -c "import json,sys;d=json.load(sys.stdin);print(eval(sys.argv[1]))" "$1"; }

OWNER="${GITHUB_OWNER:-}"
if [ -z "$OWNER" ]; then
  OWNER="$(curl -fsS "${AUTH[@]}" "$API/user" | json 'd["login"]')"
fi
echo "owner: $OWNER  repo: $REPO"

# 1. Create the repository (idempotent).
STATUS="$(curl -sS -o /tmp/repo_create.json -w '%{http_code}' "${AUTH[@]}" -X POST "$API/user/repos" \
  -d "$(python3 -c 'import json,sys;print(json.dumps({"name":sys.argv[1],"description":sys.argv[2],"private":False,"has_issues":True,"has_wiki":False,"has_projects":False,"auto_init":False}))' "$REPO" "$DESCRIPTION")")"
case "$STATUS" in
  201) echo "repository created" ;;
  422) echo "repository already exists (continuing)" ;;
  *) echo "repository creation failed: HTTP $STATUS"; cat /tmp/repo_create.json; exit 1 ;;
esac

# 2. Push the prepared history without leaving the token in .git/config.
ASKPASS="$(mktemp)"; chmod 700 "$ASKPASS"
cleanup() { rm -f "$ASKPASS" /tmp/repo_create.json /tmp/release.json; }
trap cleanup EXIT
printf '#!/bin/sh\nprintf "%%s\\n" "$GITHUB_TOKEN"\n' > "$ASKPASS"
git -C "$SRC" remote remove origin 2>/dev/null || true
git -C "$SRC" remote add origin "https://github.com/$OWNER/$REPO.git"
GIT_ASKPASS="$ASKPASS" GITHUB_TOKEN="$GITHUB_TOKEN" \
  git -C "$SRC" -c credential.helper= push -u origin main
echo "pushed main"

# 3. Create the release (idempotent: reuse an existing tag's release).
STATUS="$(curl -sS -o /tmp/release.json -w '%{http_code}' "${AUTH[@]}" -X POST "$API/repos/$OWNER/$REPO/releases" \
  -d "$(python3 -c 'import json,sys;print(json.dumps({"tag_name":sys.argv[1],"name":sys.argv[2],"body":open(sys.argv[3]).read(),"draft":False,"prerelease":False}))' "$TAG" "$RELEASE_NAME" "$NOTES")")"
if [ "$STATUS" != "201" ]; then
  echo "release creation returned HTTP $STATUS; fetching existing release"
  curl -fsS "${AUTH[@]}" "$API/repos/$OWNER/$REPO/releases/tags/$TAG" -o /tmp/release.json
fi
UPLOAD_URL="$(json 'd["upload_url"].split("{")[0]' < /tmp/release.json)"
RELEASE_URL="$(json 'd["html_url"]' < /tmp/release.json)"
echo "release: $RELEASE_URL"

# 4. Upload the APK if it is not already attached.
ASSET_NAME="dns-console-2.0.0.apk"
EXISTING="$(curl -fsS "${AUTH[@]}" "$API/repos/$OWNER/$REPO/releases/tags/$TAG" | json '",".join(a["name"] for a in d["assets"])')"
if printf '%s' "$EXISTING" | grep -q "$ASSET_NAME"; then
  echo "asset already attached"
else
  curl -fsS "${AUTH[@]}" -H "Content-Type: application/vnd.android.package-archive" \
    --data-binary "@$APK" "$UPLOAD_URL?name=$ASSET_NAME" -o /tmp/asset.json
  echo "asset uploaded"
fi

# 5. Verify: repository, release, asset and its bytes.
echo "--- verification ---"
curl -fsS "${AUTH[@]}" "$API/repos/$OWNER/$REPO" | json 'd["full_name"] + " private=" + str(d["private"])'
curl -fsS "${AUTH[@]}" "$API/repos/$OWNER/$REPO/releases/tags/$TAG" \
  | json 'd["tag_name"] + " draft=" + str(d["draft"]) + " prerelease=" + str(d["prerelease"]) + " assets=" + str([(a["name"], a["size"]) for a in d["assets"]])'
ASSET_API="$(curl -fsS "${AUTH[@]}" "$API/repos/$OWNER/$REPO/releases/tags/$TAG" \
  | python3 -c 'import json,sys
d=json.load(sys.stdin)
print(next(a["url"] for a in d["assets"] if a["name"]==sys.argv[1]))' "$ASSET_NAME" 2>/dev/null || true)"
if [ -n "$ASSET_API" ]; then
  curl -fsSL "${AUTH[@]}" -H "Accept: application/octet-stream" "$ASSET_API" -o /tmp/downloaded.apk
  LOCAL="$(sha256sum "$APK" | cut -d' ' -f1)"
  REMOTE="$(sha256sum /tmp/downloaded.apk | cut -d' ' -f1)"
  echo "local  sha256 $LOCAL"
  echo "remote sha256 $REMOTE"
  [ "$LOCAL" = "$REMOTE" ] && echo "asset matches the verified APK" || { echo "ASSET MISMATCH"; exit 1; }
  rm -f /tmp/downloaded.apk
  echo "download URL: https://github.com/$OWNER/$REPO/releases/download/$TAG/$ASSET_NAME"
fi
echo "done"

#!/usr/bin/env bash
# Writes the GitHub release notes for one version: a header with the logo and the store
# buttons, then the changelog, the translation status, the downloads and the dependencies.
#
#   release-body.sh <dir with the release files> <dependencies.md>
#
# Reads VERSION, GITHUB_REPOSITORY and IOS_MIN_VERSION from the environment, CHANGELOG.md and
# the git tags from the working tree. Writes release-body.md (the GitHub release) and
# release-notes.md (this version's changelog section alone, which the AltStore feed carries).
# <dependencies.md> may be empty or missing; the Dependencies section is then left out.
#
# Optional overrides, for rebuilding the page of an older release:
#   PREV_VERSION    previous release, when the tag before this one was never published
#   CHANGELOG_FILE  changelog text to use instead of the CHANGELOG.md section
#   NOTE_FILE       gray note under the header; an empty file means no note
#   ANDROID_MIN     oldest Android version (default 8.0)
#   FULL_ENGINES    engines in the full APK (default "ExoPlayer, mpv and KitePlayer")
#   LITE_MISSING    engines the lite APK lacks (default "mpv or KitePlayer")
set -euo pipefail

FILES=$1
DEPS=${2:-}
: "${VERSION:?VERSION is not set}" "${GITHUB_REPOSITORY:?GITHUB_REPOSITORY is not set}"
BASE="https://github.com/${GITHUB_REPOSITORY}/releases/download/v${VERSION}"
IOS_MIN=${IOS_MIN_VERSION:-15.0}
# minSdk: 26 in androidApp/module.yaml.
ANDROID_MIN=${ANDROID_MIN:-8.0}
FULL_ENGINES=${FULL_ENGINES:-ExoPlayer, mpv and KitePlayer}
LITE_MISSING=${LITE_MISSING:-mpv or KitePlayer}

# The previous release is the newest tag below this version. This version is added to the list,
# because its tag does not exist yet when a new release is written.
if [ -n "${PREV_VERSION:-}" ]; then
  PREV=$PREV_VERSION
else
  PREV=$( { git tag --list 'v*' | sed 's/^v//'; echo "$VERSION"; } | sort -uV \
    | awk -v v="$VERSION" '$0 == v { print prev; exit } { prev = $0 }')
fi

if [ -n "${CHANGELOG_FILE:-}" ]; then
  cp "$CHANGELOG_FILE" release-notes.md
  cp "$CHANGELOG_FILE" release-changelog.md
else
  # This version's own section, for the AltStore feed and as a check that the section exists.
  awk -v ver="## ${VERSION}" '
    $0 == ver { found = 1; next }
    found && /^## / { exit }
    found { print }
  ' CHANGELOG.md > release-notes.md
  if [ ! -s release-notes.md ]; then
    echo "::error::CHANGELOG.md has no section for ${VERSION}" >&2
    exit 1
  fi

  # From this version's heading down to the previous release's heading.
  awk -v start="## ${VERSION}" -v stop="## ${PREV}" '
    $0 == start { started = 1 }
    !started { next }
    $0 == stop { exit }
    { print }
  ' CHANGELOG.md > release-changelog-raw.md

  # One version: drop its heading, since the fold's title covers it.
  # Several versions (an untagged section in between): keep every heading.
  SECTIONS=$(grep -c '^## ' release-changelog-raw.md || true)
  if [ "$SECTIONS" = "1" ]; then
    sed -e '/^## /d' release-changelog-raw.md | sed -e 's/^### /#### /' -e '/./,$!d' > release-changelog.md
  else
    sed -e 's/^### /#### /' -e 's/^## /### /' release-changelog-raw.md > release-changelog.md
  fi
  rm -f release-changelog-raw.md
fi

size_mb() {
  local bytes
  bytes=$(stat -c%s "$1" 2>/dev/null || stat -f%z "$1")
  echo "$(( (bytes + 524288) / 1048576 )) MB"
}

# The first file matching a pattern, or nothing.
asset() {
  local f
  for f in "$FILES"/$1; do
    [ -f "$f" ] || continue
    basename "$f"
    return 0
  done
  return 0
}

FULL=$(asset "*-full-universal.apk")
# Older releases also ship one APK per CPU type; they get a line under the universal one.
ABIS=""
for abi in arm64-v8a armeabi-v7a x86 x86_64; do
  f=$(asset "*-full-${abi}.apk")
  [ -n "$f" ] || continue
  ABIS="${ABIS}${ABIS:+ · }<a href=\"${BASE}/${f}\">${abi}</a> $(size_mb "$FILES/$f")"
done
EXO=$(asset "*-exo-only.apk")
# Release 0.28.0 also ships the exoOnly build as one APK per CPU type.
EXO_ABIS=""
for abi in arm64-v8a armeabi-v7a x86_64; do
  f=$(asset "*-exo-only-${abi}.apk")
  [ -n "$f" ] || continue
  EXO_ABIS="${EXO_ABIS}${EXO_ABIS:+ · }<a href=\"${BASE}/${f}\">${abi}</a> $(size_mb "$FILES/$f")"
done
IPA=$(asset "*-ios.ipa")
DMG=$(asset "*.dmg")
MSI=$(asset "*.msi")
DEB=$(asset "*.deb")
BRIDGE=$(asset "*-web-bridge.jar")

# Pin images to this checkout's commit. A version tag may predate new artwork on a rerun.
# Old release pages still keep immutable image URLs if the assets later move.
ASSET_COMMIT=$(git rev-parse --verify HEAD)
RAW="https://raw.githubusercontent.com/${GITHUB_REPOSITORY}/${ASSET_COMMIT}"
ALTSTORE="https://celloserenity.github.io/altdirect/?url=https://raw.githubusercontent.com/${GITHUB_REPOSITORY}/refs/heads/master/altstore_yuroyami.json"
WEBLATE="https://hosted.weblate.org/engage/syncplay-mobile/"
WEB_APP="https://synkplay.vps.webdock.cloud"

{
  # Logo on the left, store buttons in a 2x2 grid.
  echo '<table align="center"><tr>'
  echo "<td align=\"center\" rowspan=\"2\"><img src=\"${RAW}/art/synkplay_app_badge_512.png\" width=\"128\" alt=\"Synkplay\"></td>"
  echo "<td align=\"center\"><a href=\"https://play.google.com/store/apps/details?id=com.yuroyami.syncplay\"><img src=\"${RAW}/art/badges/google-play.png\" width=\"150\" alt=\"Get it on Google Play\"></a></td>"
  echo "<td align=\"center\"><a href=\"https://apps.apple.com/us/app/synkplay/id6760187432\"><img src=\"${RAW}/art/badges/app-store.png\" width=\"150\" alt=\"Download on the App Store\"></a></td>"
  echo '</tr><tr>'
  echo "<td align=\"center\"><a href=\"https://apt.izzysoft.de/fdroid/index/apk/com.reddnek.syncplay\"><img src=\"${RAW}/art/badges/IzzyOnDroid.png\" width=\"150\" alt=\"Get it on IzzyOnDroid\"></a></td>"
  echo "<td align=\"center\"><a href=\"${ALTSTORE}\"><img src=\"${RAW}/art/badges/AltSource_Blue.png\" width=\"150\" alt=\"Add the AltStore source\"></a></td>"
  echo '</tr></table>'
  echo
  # Store review lags the GitHub release by a few days.
  if [ -z "${NOTE_FILE+set}" ]; then
    echo "> This release is not on Google Play or the App Store yet."
    echo
  elif [ -s "$NOTE_FILE" ]; then
    cat "$NOTE_FILE"
    echo
  fi

  if [ -n "$PREV" ]; then
    echo "<details open><summary><h2>Changelog <sub>since v${PREV}</sub></h2></summary>"
  else
    echo "<details open><summary><h2>Changelog</h2></summary>"
  fi
  echo
  cat release-changelog.md
  echo
  echo "</details>"
  echo

  echo "## Translations &nbsp;<a href=\"${WEBLATE}\"><img src=\"https://hosted.weblate.org/widget/syncplay-mobile/svg-badge.svg\" alt=\"Translation status\" height=\"20\"></a>"
  echo
  echo "Help translate Synkplay on [Weblate](${WEBLATE})."
  echo

  echo "<details><summary><h2>Downloads</h2></summary>"
  echo

  # Fixed column widths keep every download table the same width.
  COL=380

  if [ -n "$FULL" ] || [ -n "$EXO" ]; then
    echo "<table>"
    echo "<tr><th colspan=\"2\">Android &nbsp;<img src=\"https://img.shields.io/badge/${ANDROID_MIN}%2B-3DDC84?logo=android&logoColor=white&label=\" alt=\"Android ${ANDROID_MIN} and up\" height=\"20\"></th></tr>"
    printf '<tr><th width="%s">Full universal build</th><th width="%s">Lite IzzyOnDroid build</th></tr>\n' "$COL" "$COL"
    printf '<tr>'
    for f in "$FULL" "$EXO"; do
      if [ -n "$f" ]; then
        printf '<td align="center"><a href="%s/%s"><b>%s</b></a><br><sub>%s</sub>' \
          "$BASE" "$f" "$f" "$(size_mb "$FILES/$f")"
        [ "$f" = "$FULL" ] && [ -n "$ABIS" ] && printf '<br><sub>One CPU only: %s</sub>' "$ABIS"
        [ "$f" = "$EXO" ] && [ -n "$EXO_ABIS" ] && printf '<br><sub>One CPU only: %s</sub>' "$EXO_ABIS"
        printf '</td>'
      else
        printf '<td align="center">Not in this release</td>'
      fi
    done
    printf '</tr>\n'
    echo "<tr><td>✔️ All three engines (${FULL_ENGINES})</td><td>❌ ExoPlayer only, no ${LITE_MISSING}</td></tr>"
    echo "</table>"
    echo
  fi

  if [ -n "$IPA" ]; then
    echo "<table>"
    printf '<tr><th width="%s">iOS &nbsp;<img src="https://img.shields.io/badge/%s%%2B-000000?logo=apple&logoColor=white&label=" alt="iOS %s and up" height="20"></th></tr>\n' \
      "$((COL * 2))" "$IOS_MIN" "$IOS_MIN"
    printf '<tr><td align="center"><a href="%s/%s"><b>%s</b></a><br><sub>%s</sub><br><br>To sideload, follow the <a href="https://github.com/%s/wiki/How-to-install-the-app-on-iOS">install guide</a>. Otherwise, get it from the <a href="https://apps.apple.com/us/app/synkplay/id6760187432">App Store</a>.</td></tr>\n' \
      "$BASE" "$IPA" "$IPA" "$(size_mb "$FILES/$IPA")" "$GITHUB_REPOSITORY"
    echo "</table>"
    echo
  fi

  if [ -n "$DMG" ] || [ -n "$MSI" ] || [ -n "$DEB" ]; then
    echo "<table>"
    echo "<tr><th colspan=\"2\">Desktop</th></tr>"
    for pair in "macOS:$DMG" "Windows:$MSI" "Linux:$DEB"; do
      label=${pair%%:*}
      file=${pair#*:}
      [ -n "$file" ] || continue
      printf '<tr><td width="%s">%s</td><td width="%s" align="center"><a href="%s/%s"><b>%s</b></a><br><sub>%s</sub></td></tr>\n' \
        "$COL" "$label" "$COL" "$BASE" "$file" "$file" "$(size_mb "$FILES/$file")"
    done
    echo "</table>"
    echo
  fi

  if [ -n "$BRIDGE" ]; then
    echo "<table>"
    printf '<tr><th width="%s">For your own Syncplay server</th></tr>\n' "$((COL * 2))"
    printf '<tr><td align="center"><a href="%s/%s"><b>%s</b></a><br><sub>%s</sub><br><br>The web bridge lets <a href="%s">Synkplay for the web</a> join rooms on your server. To set it up, follow the <a href="https://github.com/%s/blob/master/docs/WEB_BRIDGE.md">guide</a>.</td></tr>\n' \
      "$BASE" "$BRIDGE" "$BRIDGE" "$(size_mb "$FILES/$BRIDGE")" "$WEB_APP" "$GITHUB_REPOSITORY"
    echo "</table>"
    echo
  fi

  echo "</details>"
  echo

  if [ -n "$DEPS" ] && [ -s "$DEPS" ]; then
    echo "<details><summary><h2>Dependencies</h2></summary>"
    echo
    cat "$DEPS"
    echo
    echo "</details>"
  fi
} > release-body.md

echo "release-body.md written: $(wc -l < release-body.md) lines, changelog since ${PREV:-the beginning}"

#!/bin/sh
# Puts LiveryEmbed.xcframework in ios/Frameworks: the one a path in LIVERY_EMBED_XCFRAMEWORK names
# (a build of this repository: ./gradlew :livery-embed:assembleLiveryEmbedReleaseXCFramework), or the
# one of release $1, whose SHA-256 is in LiveryEmbed.sha256 beside this script.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
to="$here/Frameworks"
mkdir -p "$to"

if [ -n "${LIVERY_EMBED_XCFRAMEWORK:-}" ]; then
  rm -rf "$to/LiveryEmbed.xcframework"
  cp -R "$LIVERY_EMBED_XCFRAMEWORK" "$to/LiveryEmbed.xcframework"
  echo local > "$to/version"
  exit 0
fi

if [ -d "$to/LiveryEmbed.xcframework" ] && [ "$(cat "$to/version" 2>/dev/null)" = "$1" ]; then exit 0; fi
if [ ! -f "$here/LiveryEmbed.sha256" ]; then
  echo "This checkout has no released LiveryEmbed.xcframework. Build it and set LIVERY_EMBED_XCFRAMEWORK to its path." >&2
  exit 1
fi
zip=$(mktemp -t livery-embed)
trap 'rm -f "$zip"' EXIT
curl --fail --silent --show-error --location --retry 3 --output "$zip" \
  "https://github.com/yschimke/livery/releases/download/v$1/LiveryEmbed.xcframework.zip"
echo "$(cat "$here/LiveryEmbed.sha256")  $zip" | shasum -a 256 -c - >/dev/null
rm -rf "$to/LiveryEmbed.xcframework"
unzip -q "$zip" -d "$to"
echo "$1" > "$to/version"

#!/bin/sh
# Builds the signed APK, commits + tags the version and publishes it as a GitHub release (APK + icon.png).
# The app's update card picks the APK up from the latest release.
#   sh scripts/release.sh 2026120103 "Was ist neu …"
set -e
cd "$(dirname "$0")/.."
CODE="$1"; NOTES="${2:-}"
[ -n "$CODE" ] || { echo "Aufruf: sh scripts/release.sh <versionCode yyyymmddNN> [\"Notizen\"]"; exit 1; }
REPO=rolfwalker71-commits/AndroidTravelBuddy

sh scripts/build-apk.sh "$CODE"
NAME=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
TAG="v$NAME-$CODE"
APK="../AndroidTravelBuddy-$NAME-$CODE.apk"

# Latest APK also lives in the repo (apk/), older ones are removed. icon.png (1024 px, from the iOS app) is in the root.
mkdir -p apk && rm -f apk/*.apk && cp "$APK" apk/

git add -A
git diff --cached --quiet || git commit -m "Release $NAME ($CODE)"
git tag -a "$TAG" -m "TravelBuddy $NAME ($CODE)"
git push origin HEAD "$TAG"

[ -n "$NOTES" ] || NOTES="TravelBuddy $NAME, Build $CODE. Installation: APK herunterladen und öffnen. Bestehende Installationen aktualisieren sich über Konto → App-Update."
# App icon as icon.png so the download page (repohub) shows it.
gh release create "$TAG" "$APK" icon.png -R "$REPO" --title "TravelBuddy $NAME ($CODE)" --notes "$NOTES"
echo "Release $TAG veröffentlicht."

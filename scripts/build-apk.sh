#!/bin/sh
# Builds the signed release APK and copies it to the Android workspace folder.
#   sh scripts/build-apk.sh              → uses versionCode from app/build.gradle.kts
#   sh scripts/build-apk.sh 2026120102   → sets versionCode first
set -e
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 21)}"

if [ -n "$1" ]; then
  sed -i '' "s/versionCode = [0-9]*/versionCode = $1/" app/build.gradle.kts
fi
[ -f keystore.properties ] || { echo "keystore.properties fehlt (Signierschlüssel)"; exit 1; }

./gradlew --console=plain -q assembleRelease

NAME=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
CODE=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts)
OUT="../AndroidTravelBuddy-$NAME-$CODE.apk"
cp app/build/outputs/apk/release/app-release.apk "$OUT"
echo "APK: $(cd .. && pwd)/AndroidTravelBuddy-$NAME-$CODE.apk ($(du -h "$OUT" | cut -f1))"

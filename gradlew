#!/usr/bin/env sh
# Source-only bootstrap: pins Gradle and verifies its published SHA-256.
set -eu
VERSION=8.14
BASE="${GRADLE_USER_HOME:-$HOME/.gradle}/dagrion-bootstrap"
DIR="$BASE/gradle-$VERSION"
if [ ! -x "$DIR/bin/gradle" ]; then
 mkdir -p "$BASE"
 curl -fL --connect-timeout 15 --max-time 300 --retry 2 "https://services.gradle.org/distributions/gradle-$VERSION-bin.zip" -o "$BASE/gradle.zip"
 curl -fL --connect-timeout 15 --max-time 300 --retry 2 "https://services.gradle.org/distributions/gradle-$VERSION-bin.zip.sha256" -o "$BASE/gradle.sha256"
 (cd "$BASE" && printf '%s  gradle.zip\n' "$(cat gradle.sha256)" | sha256sum -c -)
 unzip -q -o "$BASE/gradle.zip" -d "$BASE"
fi
exec "$DIR/bin/gradle" "$@"

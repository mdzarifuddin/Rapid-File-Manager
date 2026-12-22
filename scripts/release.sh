#!/usr/bin/env bash
# Builds the signed APK and publishes it as a GitHub release. Installed copies of the app find it
# within a few hours and offer the update.
#
#   scripts/release.sh "What changed, in a few lines"
#
# Raise versionCode and versionName in app/build.gradle.kts first. Needs the GitHub CLI, logged in.
set -euo pipefail
cd "$(dirname "$0")/.."

notes=${1:?Usage: scripts/release.sh "What changed"}
version=$(sed -n 's/.*versionName = "\(.*\)"/\1/p' app/build.gradle.kts)
tag="v$version"

if git rev-parse -q --verify "refs/tags/$tag" >/dev/null || gh release view "$tag" >/dev/null 2>&1; then
    echo "$tag is already released. Raise versionCode and versionName first." >&2
    exit 1
fi
if [ -n "$(git status --porcelain)" ]; then
    echo "Commit your changes first, so the release matches the code on GitHub." >&2
    exit 1
fi

export JAVA_HOME="${JAVA_HOME:-/c/Program Files/Android/Android Studio/jbr}"
./gradlew :engine:test :app:assembleRelease

apk="$LOCALAPPDATA/FileManagerPro-build/app/outputs/apk/release/app-release.apk"
named="$(mktemp -d)/RapidFileManager-$version.apk"
cp "$apk" "$named"

git push origin main
gh release create "$tag" "$named" --target main --title "Rapid File Manager $version" --notes "$notes"
echo "Released $tag"

#!/usr/bin/env bash
# Build, verify, and publish an InnerTunev2 release to GitHub.
#
# Usage: scripts/release.sh
#
# The version is taken from app/build.gradle.kts (versionCode/versionName); the release
# notes are fastlane/metadata/android/en-US/changelogs/<versionCode>.txt. Commit the bump
# and changelog first — this script refuses to run on a dirty tree or a tag that exists.
set -euo pipefail

REPO="miadninezero/InnerTunev2"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [ -z "${JAVA_HOME:-}" ] && [ -d /workspace/tools/jdk-21.0.13.1+2 ]; then
    export JAVA_HOME=/workspace/tools/jdk-21.0.13.1+2
fi
if [ -n "${JAVA_HOME:-}" ]; then
    export PATH="$JAVA_HOME/bin:$PATH"
fi

fail() {
    echo "release: $*" >&2
    exit 1
}

VERSION_NAME=$(grep -m1 -E '^[[:space:]]*versionName[[:space:]]*=' app/build.gradle.kts | sed -E 's/.*"(.*)".*/\1/')
VERSION_CODE=$(grep -m1 -E '^[[:space:]]*versionCode[[:space:]]*=' app/build.gradle.kts | sed -E 's/[^0-9]*([0-9]+).*/\1/')
[ -n "$VERSION_NAME" ] || fail "could not read versionName from app/build.gradle.kts"
[ -n "$VERSION_CODE" ] || fail "could not read versionCode from app/build.gradle.kts"
TAG="v$VERSION_NAME"
CHANGELOG="fastlane/metadata/android/en-US/changelogs/${VERSION_CODE}.txt"
APK="app/build/outputs/apk/release/app-release.apk"

[ -s "$CHANGELOG" ] || fail "changelog $CHANGELOG is missing or empty"
[ -z "$(git status --porcelain)" ] || fail "working tree is dirty; commit or stash first"
command -v gh >/dev/null 2>&1 || fail "gh CLI is not installed"
if git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
    fail "tag $TAG already exists"
fi
if gh release view "$TAG" -R "$REPO" >/dev/null 2>&1; then
    fail "release $TAG already exists on GitHub"
fi

# Version must come from the manifest at runtime: no code may read the compile-time
# BuildConfig constant, whose string Kotlin inlines and incremental builds can leave stale.
if grep -rn "BuildConfig\.VERSION_NAME" app/src/main/java; then
    fail "code reads BuildConfig.VERSION_NAME; use Updater.currentVersion(context) instead"
fi

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ] && [ -f local.properties ]; then
    SDK=$(grep -E '^sdk\.dir=' local.properties | cut -d= -f2- || true)
fi
if [ -z "$SDK" ] || [ ! -d "$SDK" ]; then
    SDK=/workspace/tools/android-sdk
fi
BUILD_TOOLS=$(find "$SDK/build-tools" -maxdepth 1 -mindepth 1 -type d 2>/dev/null | sort -V | tail -1)
[ -n "$BUILD_TOOLS" ] && [ -x "$BUILD_TOOLS/aapt2" ] && [ -x "$BUILD_TOOLS/apksigner" ] \
    || fail "aapt2/apksigner not found under $SDK/build-tools"

echo "==> Building $TAG (versionCode $VERSION_CODE)"
LOG="${TMPDIR:-/tmp}/innertune-release-$TAG.log"
if ! bash gradlew :app:assembleRelease --no-daemon \
    -Dorg.gradle.jvmargs="-Xmx1500m -XX:MaxMetaspaceSize=512m -Dfile.encoding=UTF-8" \
    -Dkotlin.daemon.jvm.options="-Xmx700m" --max-workers=1 >"$LOG" 2>&1; then
    tail -40 "$LOG" >&2
    fail "gradle build failed (full log: $LOG)"
fi
tail -3 "$LOG"
[ -s "$APK" ] || fail "APK was not produced at $APK"

echo "==> Verifying manifest and signature"
BADGING=$("$BUILD_TOOLS/aapt2" dump badging "$APK")
echo "$BADGING" | grep -q "name='com.aistudio.innertune.vntqpk'" || fail "unexpected package name"
echo "$BADGING" | grep -q "versionCode='$VERSION_CODE'" || fail "APK versionCode does not match $VERSION_CODE"
echo "$BADGING" | grep -q "versionName='$VERSION_NAME'" || fail "APK versionName does not match $VERSION_NAME"
"$BUILD_TOOLS/apksigner" verify "$APK" || fail "APK signature verification failed"

echo "==> Publishing $TAG"
gh release create "$TAG" "$APK" \
    -R "$REPO" \
    --target "$(git rev-parse HEAD)" \
    --title "InnerTune $TAG" \
    --notes-file "$CHANGELOG" \
    --latest

echo "==> Confirming release is latest"
gh release view "$TAG" -R "$REPO" --json assets -q '.assets[].name' | grep -qx 'app-release.apk' \
    || fail "APK asset is missing from release $TAG"
LATEST=$(curl -fsSL "https://api.github.com/repos/$REPO/releases/latest" \
    | python3 -c 'import json,sys; print(json.load(sys.stdin).get("tag_name",""))')
[ "$LATEST" = "$TAG" ] || fail "GitHub releases/latest is '$LATEST', expected '$TAG'"

echo "Released $TAG: https://github.com/$REPO/releases/tag/$TAG"

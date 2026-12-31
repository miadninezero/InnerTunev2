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
APK_DIR="app/build/outputs/apk/release"
ABIS=(arm64-v8a armeabi-v7a)

[ -s "$CHANGELOG" ] || fail "changelog $CHANGELOG is missing or empty"
[ -z "$(git status --porcelain)" ] || fail "working tree is dirty; commit or stash first"
command -v gh >/dev/null 2>&1 || fail "gh CLI is not installed"
# Without a release keystore AGP emits app-<abi>-release-unsigned.apk; fail before building.
SIGNED=0
if [ -f keystore.properties ] && grep -q 'storeFile' keystore.properties; then SIGNED=1; fi
if [ -n "${RELEASE_KEYSTORE_FILE:-}" ]; then SIGNED=1; fi
[ "$SIGNED" = 1 ] || fail "release signing is not configured (keystore.properties or RELEASE_KEYSTORE_FILE)"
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
for abi in "${ABIS[@]}"; do
    [ -s "$APK_DIR/app-${abi}-release.apk" ] || fail "APK was not produced at $APK_DIR/app-${abi}-release.apk"
done

echo "==> Verifying manifests and signatures"
for abi in "${ABIS[@]}"; do
    APK="$APK_DIR/app-${abi}-release.apk"
    BADGING=$("$BUILD_TOOLS/aapt2" dump badging "$APK")
    echo "$BADGING" | grep -q "name='com.aistudio.innertune.vntqpk'" || fail "unexpected package name ($abi)"
    echo "$BADGING" | grep -q "versionCode='$VERSION_CODE'" || fail "APK versionCode does not match $VERSION_CODE ($abi)"
    echo "$BADGING" | grep -q "versionName='$VERSION_NAME'" || fail "APK versionName does not match $VERSION_NAME ($abi)"
    "$BUILD_TOOLS/apksigner" verify "$APK" || fail "APK signature verification failed ($abi)"
done

STAGE=$(mktemp -d)
trap 'rm -rf "$STAGE"' EXIT
for abi in "${ABIS[@]}"; do
    cp "$APK_DIR/app-${abi}-release.apk" "$STAGE/InnerTune-${VERSION_NAME}-${abi}.apk"
done

echo "==> Publishing $TAG"
gh release create "$TAG" "$STAGE"/InnerTune-"$VERSION_NAME"-*.apk \
    -R "$REPO" \
    --target "$(git rev-parse HEAD)" \
    --title "InnerTune $TAG" \
    --notes-file "$CHANGELOG" \
    --latest

echo "==> Confirming release is latest"
ASSETS=$(gh release view "$TAG" -R "$REPO" --json assets -q '.assets[].name')
for abi in "${ABIS[@]}"; do
    echo "$ASSETS" | grep -qx "InnerTune-${VERSION_NAME}-${abi}.apk" \
        || fail "asset InnerTune-${VERSION_NAME}-${abi}.apk is missing from release $TAG"
done
LATEST=$(curl -fsSL "https://api.github.com/repos/$REPO/releases/latest" \
    | python3 -c 'import json,sys; print(json.load(sys.stdin).get("tag_name",""))')
[ "$LATEST" = "$TAG" ] || fail "GitHub releases/latest is '$LATEST', expected '$TAG'"

echo "Released $TAG: https://github.com/$REPO/releases/tag/$TAG"

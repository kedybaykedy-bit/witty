#!/usr/bin/env bash
# Rebuilds the Go bridge and the release APK in one shot.
set -euo pipefail

cd "$(dirname "$0")"

ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
NDK="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}"
export ANDROID_HOME ANDROID_NDK_HOME="$NDK"
export PATH="$PATH:$(go env GOPATH)/bin"

TARGET="${1:-android/arm64}"
echo "==> gomobile bind ($TARGET)"
gomobile bind -target="$TARGET" -androidapi 26 -ldflags="-s -w" \
    -o app/libs/wabridge.aar ./wabridge

echo "==> gradle assembleRelease"
./gradlew :app:assembleRelease --console=plain

ls -lh app/build/outputs/apk/release/app-release.apk

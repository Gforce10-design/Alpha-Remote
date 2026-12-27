#!/bin/bash
# Package the private-network Go test as a JNI library in the test APK only.
# No registration, local VPN or screen permission is required.
set -euo pipefail
cd "$(dirname "$0")/../.."
root="$PWD"
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ndk="${ANDROID_NDK_HOME:-$sdk/ndk/28.2.13676358}"
case "$(uname -s)" in
  Darwin) os=darwin-x86_64 ;;
  Linux) os=linux-x86_64 ;;
  *) echo "Use macOS or Linux with Android NDK 28." >&2; exit 2 ;;
esac
test -f mobile/host/static/index.html || {
  echo "Prepare the host with bash scripts/build-mobile.sh android first." >&2
  exit 2
}
export ANDROID_HOME="$sdk"
export PATH="$ndk/toolchains/llvm/prebuilt/$os/bin:$PATH"
(
  cd mobile/host
  export GOOS=android GOARCH=arm64 CGO_ENABLED=1
  export CC=aarch64-linux-android28-clang CXX=aarch64-linux-android28-clang++
  dir="$root/mobile/out/test-android/arm64-v8a"
  mkdir -p "$dir"
  go test -c -buildmode=c-shared -tags=integration,alphatest -trimpath -buildvcs=false \
    -ldflags='-s -w -extldflags=-Wl,-z,max-page-size=16384' -o "$dir/libalphatest.so" .
)
(cd android && ./gradlew -PalphaTransportTest :app:assembleLocalAndroidTest "$@")

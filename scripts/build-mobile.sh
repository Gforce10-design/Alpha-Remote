#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
root="$PWD"
out="$root/mobile/out"
mkdir -p "$out" mobile/host/static
rsync -a --delete web/ mobile/host/static/
python3 scripts/source-archive.py mobile/host/static/source.zip
cd mobile/host
export CGO_ENABLED=1
case "${1:-android}" in
  android)
    ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:-$HOME/Library/Android/sdk}/ndk/28.2.13676358}"
    case "$(uname -s)" in Darwin) os=darwin-x86_64;; *) os=linux-x86_64;; esac
    export PATH="$ndk/toolchains/llvm/prebuilt/$os/bin:$PATH"
    export GOOS=android
    for abi in ${ALPHA_ABIS:-arm64-v8a x86_64}; do
      case "$abi" in
        arm64-v8a) export GOARCH=arm64; arch=aarch64;;
        x86_64) export GOARCH=amd64; arch=x86_64;;
        *) echo "Unsupported ABI" >&2; exit 2;;
      esac
      lib="$out/android/$abi"
      mkdir -p "$lib"
      export CC="$arch-linux-android28-clang" CXX="$arch-linux-android28-clang++"
      go build -p 6 -trimpath -buildvcs=false -ldflags='-s -w -extldflags=-Wl,-z,max-page-size=16384' -buildmode=c-shared -o "$lib/libalphahost.so" .
      "$CC" -shared -fPIC -Wall -Werror -O2 -I"$lib" "$root/mobile/bridge.c" -L"$lib" -lalphahost -Wl,-z,max-page-size=16384 -o "$lib/libalphabridge.so"
    done
    ;;
  iphoneos|iphonesimulator)
    export GOARCH=arm64 GOOS=ios ALPHA_SDK="$1"
    mkdir -p "$out/$1"
    export PATH="$root/scripts:$PATH" CC=alpha-ios-clang
    target=arm64-apple-ios17.0
    if [[ "$1" == iphonesimulator ]]; then target="$target-simulator"; fi
    export CGO_CFLAGS="-O2 -target $target" CGO_LDFLAGS="-target $target"
    export GOCACHE="$out/go-$1"
    go build -p 6 -trimpath -buildvcs=false -ldflags="-s -w" -buildmode=c-archive -o "$out/$1/libalphahost.a" .
    ;;
  *) exit 2;;
esac

#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
version=37.0.0
base="https://github.com/HomuHomu833/android-sdk-custom/releases/download/$version"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
prepare() {
    local abi="$1" target="$2" digest="$3"
    local archive="$work/$target.tar.xz" extracted="$work/$target"
    curl --fail --location --retry 3 "$base/android-sdk-$target.tar.xz" -o "$archive"
    printf '%s  %s\n' "$digest" "$archive" | sha256sum --check
    mkdir -p "$extracted"
    tar -xJf "$archive" -C "$extracted"
    local -a binaries
    mapfile -t binaries < <(find "$extracted" -type f -name aapt2)
    if [[ ${#binaries[@]} -ne 1 ]]; then
        echo "Expected exactly one aapt2 executable for $abi" >&2
        exit 1
    fi
    local dest="$root/app/src/main/jniLibs/$abi"
    mkdir -p "$dest"
    install -m 0755 "${binaries[0]}" "$dest/libaapt2.so"
    if [[ "$abi" == armeabi-v7a ]]; then
        local platform="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}/platforms/android-36/android.jar"
        if [[ ! -f "$platform" ]]; then
            echo "Android API 36 platform missing; install platforms;android-36" >&2
            exit 1
        fi
        local assets="$root/app/src/main/assets/preview-sdk/android-36"
        mkdir -p "$assets"
        install -m 0644 "$platform" "$assets/android.jar"
        (cd "$assets" && sha256sum android.jar | cut -d ' ' -f 1 > android.jar.sha256)
    fi
    readelf -h "$dest/libaapt2.so"
    readelf -d "$dest/libaapt2.so"
}
prepare armeabi-v7a armv7a-linux-androideabi a68c4db72e14ccfabb0f1bfd56b3835f57e2c88c96e5af5e58170324b2e6c6d9
prepare arm64-v8a aarch64-linux-android b484e5bfe51f22dca25b93286151cea5256177debdafc28b9e3977d88857cb98

#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
abi="$1"
case "$abi" in
  arm64-v8a) target=aarch64-linux-android; clang=aarch64-linux-android ;;
  armeabi-v7a) target=armv7-linux-androideabi; clang=armv7a-linux-androideabi ;;
  x86_64) target=x86_64-linux-android; clang=x86_64-linux-android ;;
  x86) target=i686-linux-android; clang=i686-linux-android ;;
  *) exit 2 ;;
esac
ndk="${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to Android NDK r27 or newer}"
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
key="${target//-/_}"
export "CC_$key=$tools/${clang}29-clang"
export "AR_$key=$tools/llvm-ar"
export "CARGO_TARGET_${key^^}_LINKER=$tools/${clang}29-clang"
export "CARGO_TARGET_${key^^}_RUSTFLAGS=-C link-arg=-Wl,-z,max-page-size=16384"
rustup target add "$target"
cargo build --release --locked --manifest-path Link/Cargo.toml --target "$target"
dir="android/app/src/main/jniLibs/$abi"
mkdir -p "$dir"
cp "Link/target/$target/release/libdeskpilot_link.so" "$dir/"
"$tools/llvm-nm" -D "$dir/libdeskpilot_link.so" | grep Java_com_umer_deskpilot_InternetLink_open

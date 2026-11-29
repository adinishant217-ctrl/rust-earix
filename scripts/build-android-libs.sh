#!/usr/bin/env bash
# Build the Rust Android libraries and generate Kotlin bindings.
# Runs on a CI runner (or any machine with the NDK); never required for editing.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

: "${ANDROID_NDK_HOME:?ANDROID_NDK_HOME must point at an installed NDK}"
JNI_DIR="$ROOT/android/app/src/main/jniLibs"
BINDINGS_DIR="$ROOT/android/app/src/main/java"

ABIS=("arm64-v8a:aarch64-linux-android" "armeabi-v7a:armv7-linux-androideabi" "x86_64:x86_64-linux-android")

echo "== Rust Android cross-compilation =="
for pair in "${ABIS[@]}"; do
  abi="${pair%%:*}"
  target="${pair##*:}"
  echo "-- $abi ($target)"
  cargo ndk --target "$target" --platform 24 --output-dir "$JNI_DIR" build -p earix-ffi --release
done

echo "== UniFFI Kotlin bindings =="
cargo build -p earix-ffi --release
mkdir -p "$BINDINGS_DIR"
cargo run -p earix-ffi --bin uniffi-bindgen -- generate \
  --library target/release/libearix_ffi.so \
  --language kotlin \
  --out-dir "$BINDINGS_DIR" \
  --no-format

echo "== Result =="
find "$JNI_DIR" -name '*.so' -printf '%p %k KB\n'
find "$BINDINGS_DIR" -name '*.kt' -newermt '-10 minutes' -printf '%p\n'

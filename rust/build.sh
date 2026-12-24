#!/bin/sh
# Bangun libnscore.so (JNI) dan libnsd.so (helper ADB/root).
set -e
cd "$(dirname "$0")"
OUT=../app/src/main/jniLibs
cargo ndk -t arm64-v8a -t x86_64 --platform 30 -o "$OUT" build --release
cp target/aarch64-linux-android/release/nsd "$OUT/arm64-v8a/libnsd.so"
cp target/x86_64-linux-android/release/nsd "$OUT/x86_64/libnsd.so"
echo "Selesai: $OUT"

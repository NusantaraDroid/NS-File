# Bangun libnscore.so (JNI) dan libnsd.so (helper ADB/root) di Windows.
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
$out = "../app/src/main/jniLibs"
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 --platform 30 -o $out build --release
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Copy-Item target/aarch64-linux-android/release/nsd "$out/arm64-v8a/libnsd.so" -Force
Copy-Item target/armv7-linux-androideabi/release/nsd "$out/armeabi-v7a/libnsd.so" -Force
Copy-Item target/x86_64-linux-android/release/nsd "$out/x86_64/libnsd.so" -Force
Write-Host "Selesai: $out"

#!/bin/sh
# Ambil proot dari repo Termux ke jniLibs (butuh curl dan dpkg-deb).
set -eu
out="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/jniLibs"
repo=https://packages.termux.dev/apt/termux-main
for pair in aarch64:arm64-v8a arm:armeabi-v7a x86_64:x86_64; do
  arch=${pair%:*}; dest="$out/${pair#*:}"; tmp=$(mktemp -d); mkdir -p "$dest"
  curl -fsSL "$repo/dists/stable/main/binary-$arch/Packages" -o "$tmp/index"
  for p in proot libtalloc libandroid-shmem; do
    file=$(awk -v p="$p" '$1=="Package:"{n=$2} $1=="Filename:"&&n==p{print $2}' "$tmp/index")
    curl -fsSL "$repo/$file" -o "$tmp/$p.deb"; dpkg-deb -x "$tmp/$p.deb" "$tmp/root"
  done
  u="$tmp/root/data/data/com.termux/files/usr"
  cp "$u/bin/proot" "$dest/libproot.so"
  cp "$u/libexec/proot/loader" "$dest/libproot-loader.so"
  [ ! -f "$u/libexec/proot/loader32" ] || cp "$u/libexec/proot/loader32" "$dest/libproot-loader32.so"
  cp -L "$u/lib/libtalloc.so.2" "$dest/libtalloc.so"
  cp "$u/lib/libandroid-shmem.so" "$dest/"
  rm -rf "$tmp"
done

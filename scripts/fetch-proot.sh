#!/usr/bin/env bash
# Puts an ARM64 proot launcher into app/src/main/jniLibs/arm64-v8a so the APK can start
# the engine on Android 10+ (files in nativeLibraryDir are the only app files Android lets
# us exec). Uses Termux's prebuilt proot and talloc packages and renames them to lib*.so,
# because the APK only extracts files with that pattern.
#
# Status: UNVERIFIED ON HARDWARE. This is the phase 2 proof-of-concept path. A
# reproducible NDK build of proot from source replaces it before any release, and the
# GPL-2.0 (proot) / LGPL-3.0 (talloc) source offer must ship with the app.
set -euo pipefail

repo="https://packages.termux.dev/apt/termux-main"
out="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/jniLibs/arm64-v8a"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

curl -fsSL "$repo/dists/stable/main/binary-aarch64/Packages" -o "$work/Packages"

fetch() { # package name -> extracted data dir
  local pkg="$1" file sha
  file=$(awk -v p="$pkg" '$1=="Package:"{cur=$2} cur==p && $1=="Filename:"{print $2; exit}' "$work/Packages")
  sha=$(awk -v p="$pkg" '$1=="Package:"{cur=$2} cur==p && $1=="SHA256:"{print $2; exit}' "$work/Packages")
  [ -n "$file" ] || { echo "package $pkg not found" >&2; exit 1; }
  curl -fsSL "$repo/$file" -o "$work/$pkg.deb"
  echo "$sha  $work/$pkg.deb" | sha256sum -c - >&2
  mkdir -p "$work/$pkg"
  (cd "$work/$pkg" && ar x "../$pkg.deb" && tar xf data.tar.*)
  echo "$work/$pkg/data/data/com.termux/files/usr"
}

proot=$(fetch proot)
talloc=$(fetch libtalloc)

mkdir -p "$out"
cp "$proot/bin/proot" "$out/libproot.so"
cp "$proot/libexec/proot/loader" "$out/libproot-loader.so"
cp "$(readlink -f "$talloc/lib/libtalloc.so.2")" "$out/libtalloc.so"

# Point proot at the renamed talloc and drop Termux's hardcoded library path.
patchelf --replace-needed libtalloc.so.2 libtalloc.so "$out/libproot.so"
patchelf --remove-rpath "$out/libproot.so" || true
patchelf --set-soname libtalloc.so "$out/libtalloc.so"
chmod 755 "$out"/*.so
ls -la "$out"

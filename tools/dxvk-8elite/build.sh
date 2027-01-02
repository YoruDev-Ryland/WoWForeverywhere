#!/usr/bin/env bash
# Builds the DXVK that the Snapdragon 8 Elite profile uses: DXVK 2.4.1 for Windows on ARM64 with
# dxvk-2.4.1-8elite.patch, packed like the other DXVK component.
#   build.sh LLVM_MINGW_DIR [OUTPUT.wcp]
# Needs git, meson, ninja, glslangValidator, python3 and zstd.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO_DIR="$(cd "$HERE/../.." && pwd)"
MINGW="$(cd "${1:?usage: build.sh LLVM_MINGW_DIR [OUTPUT.wcp]}" && pwd)"
VERSION=2.4.1-wow-aarch64-8elite
OUTPUT="${2:-$REPO_DIR/app/src/main/assets/bundled_components/dxvk-$VERSION.wcp}"
DXVK_TAG=v2.4.1
DXVK_COMMIT=0cf05780abd7250c2cd713b7749cf32180157cf5

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
export PATH="$MINGW/bin:$PATH"

git -c advice.detachedHead=false clone -q --depth 1 --branch "$DXVK_TAG" --recurse-submodules --shallow-submodules \
    https://github.com/doitsujin/dxvk.git "$WORK/dxvk"
if [ "$(git -C "$WORK/dxvk" rev-parse HEAD)" != "$DXVK_COMMIT" ]; then
    echo "DXVK $DXVK_TAG is no longer commit $DXVK_COMMIT" >&2
    exit 1
fi
git -C "$WORK/dxvk" apply "$HERE/dxvk-2.4.1-8elite.patch"

T=aarch64-w64-mingw32
cat > "$WORK/arm64.txt" <<EOF
[binaries]
c = '$T-clang'
cpp = '$T-clang++'
ar = '$T-ar'
strip = '$T-strip'
windres = '$T-windres'
[properties]
needs_exe_wrapper = true
[host_machine]
system = 'windows'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
[built-in options]
cpp_args = ['-include', 'algorithm']
# No PE timestamp, so repeated builds with the same toolchain have identical bytes.
c_link_args = ['-Wl,--no-insert-timestamp']
cpp_link_args = ['-Wl,--no-insert-timestamp']
EOF
meson setup --cross-file "$WORK/arm64.txt" --buildtype release -Denable_d3d8=false -Denable_d3d9=false \
    "$WORK/build" "$WORK/dxvk" > "$WORK/meson.log" || { cat "$WORK/meson.log" >&2; exit 1; }
ninja -C "$WORK/build" src/d3d11/d3d11.dll src/dxgi/dxgi.dll > "$WORK/ninja.log" || { tail -60 "$WORK/ninja.log" >&2; exit 1; }

PKG="$WORK/pkg"
mkdir -p "$PKG/system32" "$PKG/licenses" "$(dirname "$OUTPUT")"
cp "$WORK/build/src/d3d11/d3d11.dll" "$WORK/build/src/dxgi/dxgi.dll" "$PKG/system32/"
cp "$WORK/dxvk/LICENSE" "$PKG/licenses/DXVK.txt"
cp "$WORK/dxvk/subprojects/libdisplay-info/LICENSE" "$PKG/licenses/libdisplay-info.txt"
cp "$HERE/dxvk-2.4.1-8elite.patch" "$PKG/licenses/"
cp "$MINGW/LICENSE.TXT" "$PKG/licenses/LLVM.txt"
cp "$MINGW/$T/share/mingw32/"COPYING* "$PKG/licenses/"
cat > "$PKG/profile.json" <<EOF
{
  "type": "DXVK",
  "versionName": "$VERSION",
  "versionCode": 1,
  "description": "DXVK 2.4.1 for Windows on ARM64 with tools/dxvk-8elite/dxvk-2.4.1-8elite.patch, for the Snapdragon 8 Elite.",
  "files": [
    { "source": "system32/dxgi.dll", "target": "\${system32}/dxgi.dll" },
    { "source": "system32/d3d11.dll", "target": "\${system32}/d3d11.dll" }
  ]
}
EOF
python3 - "$PKG" "$WORK/pkg.tar" <<'EOF'
import os, sys, tarfile
root, out = sys.argv[1:]
with tarfile.open(out, "w", format=tarfile.USTAR_FORMAT) as tar:
    names = sorted(os.path.relpath(os.path.join(d, n), root) for d, dirs, files in os.walk(root) for n in dirs + files)
    # Last, because the app takes it as the sign that everything is there.
    names.sort(key=lambda name: name == "profile.json")
    for name in names:
        info = tar.gettarinfo(os.path.join(root, name), name)
        info.uid = info.gid = info.mtime = 0
        info.uname = info.gname = ""
        info.mode = 0o755 if info.isdir() or name.endswith(".dll") else 0o644
        if info.isdir():
            tar.addfile(info)
        else:
            with open(os.path.join(root, name), "rb") as data:
                tar.addfile(info, data)
EOF
zstd -q -19 -f "$WORK/pkg.tar" -o "$OUTPUT"
echo "Built $OUTPUT"

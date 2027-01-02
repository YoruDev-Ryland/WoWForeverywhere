#!/usr/bin/env bash
# Builds the Turnip driver that the Snapdragon 8 Elite profile uses: GameNative's Mesa Turnip
# v27.0.0-gn2 for Android ARM64 with turnip-27.0.0-gn2-8elite.patch, packed as an adrenotools zip.
#   build.sh ANDROID_NDK_DIR [OUTPUT.zip]
# Needs git, meson 1.7 or newer, ninja, bison, flex, glslangValidator, pkg-config, and python3 (with mako, pyyaml, packaging).
# Set PYTHON to use the Python, and the meson next to it, of a virtual environment.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO_DIR="$(cd "$HERE/../.." && pwd)"
NDK="$(cd "${1:?usage: build.sh ANDROID_NDK_DIR [OUTPUT.zip]}" && pwd)"
OUTPUT="${2:-$REPO_DIR/app/src/main/assets/bundled_components/Turnip_v27.0.0-GN2-8elite.zip}"
TURNIP_TAG=v27.0.0-gn2
TURNIP_COMMIT=771e0851186b72d80657a459652501a3b24451b7
API=29

case "$(uname -s)" in
    Linux)  HOST_TAG=linux-x86_64; BUILD_SYS=linux ;;
    Darwin) HOST_TAG=darwin-x86_64; BUILD_SYS=darwin ;;
    *)      echo "Unsupported host OS: $(uname -s)" >&2; exit 1 ;;
esac
case "$(uname -m)" in
    x86_64|amd64) BUILD_CPU=x86_64 ;;
    arm64|aarch64) BUILD_CPU=aarch64 ;;
    *)            echo "Unsupported host CPU: $(uname -m)" >&2; exit 1 ;;
esac

TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin"
if [ ! -x "$TOOLCHAIN/aarch64-linux-android$API-clang" ]; then
    echo "Android NDK ARM64 API $API compiler not found under $TOOLCHAIN" >&2
    exit 1
fi
PYTHON_BIN="${PYTHON:-$(command -v python3)}"
export PATH="$(dirname "$PYTHON_BIN"):$PATH"
# macOS has a bison and flex too old for Mesa; Homebrew keeps the current ones off the PATH.
for tool in bison flex; do
    if [ -x "/opt/homebrew/opt/$tool/bin/$tool" ]; then export PATH="/opt/homebrew/opt/$tool/bin:$PATH"; fi
done
PKG_CONFIG_BIN="$(command -v pkg-config)"
# Would let Mesa find this computer's libraries instead of Android's.
unset PKG_CONFIG_PATH

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

git -c advice.detachedHead=false clone -q --depth 1 --branch "$TURNIP_TAG" \
    https://github.com/GameNative/mesa-turnip.git "$WORK/mesa"
if [ "$(git -C "$WORK/mesa" rev-parse HEAD)" != "$TURNIP_COMMIT" ]; then
    echo "Turnip $TURNIP_TAG is no longer commit $TURNIP_COMMIT" >&2
    exit 1
fi
git -C "$WORK/mesa" apply "$HERE/turnip-27.0.0-gn2-8elite.patch"

cat > "$WORK/cross.txt" <<EOF
[binaries]
ar = '$TOOLCHAIN/llvm-ar'
c = ['$TOOLCHAIN/aarch64-linux-android$API-clang']
cpp = ['$TOOLCHAIN/aarch64-linux-android$API-clang++', '-fno-exceptions', '-fno-unwind-tables', '-fno-asynchronous-unwind-tables', '--start-no-unused-arguments', '-static-libstdc++', '--end-no-unused-arguments']
c_ld = '$TOOLCHAIN/ld.lld'
cpp_ld = '$TOOLCHAIN/ld.lld'
strip = '$TOOLCHAIN/llvm-strip'
pkg-config = ['env', 'PKG_CONFIG_LIBDIR=$TOOLCHAIN/pkg-config', '$PKG_CONFIG_BIN']
python = ['$PYTHON_BIN']
python3 = ['$PYTHON_BIN']
python3.10 = ['$PYTHON_BIN']
python3.11 = ['$PYTHON_BIN']
python3.12 = ['$PYTHON_BIN']
python3.13 = ['$PYTHON_BIN']
python3.14 = ['$PYTHON_BIN']
python3.15 = ['$PYTHON_BIN']
python3.16 = ['$PYTHON_BIN']

[built-in options]
c_args = ['-ffile-prefix-map=$WORK=/src']
cpp_args = ['-ffile-prefix-map=$WORK=/src']
c_link_args = ['-Wl,--build-id=sha1', '-Wl,-z,max-page-size=16384']
cpp_link_args = ['-Wl,--build-id=sha1', '-Wl,-z,max-page-size=16384']

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'armv8'
endian = 'little'
EOF

cat > "$WORK/native.txt" <<EOF
[binaries]
c = ['cc']
cpp = ['c++']
python = ['$PYTHON_BIN']
python3 = ['$PYTHON_BIN']
python3.10 = ['$PYTHON_BIN']
python3.11 = ['$PYTHON_BIN']
python3.12 = ['$PYTHON_BIN']
python3.13 = ['$PYTHON_BIN']
python3.14 = ['$PYTHON_BIN']
python3.15 = ['$PYTHON_BIN']
python3.16 = ['$PYTHON_BIN']

[build_machine]
system = '$BUILD_SYS'
cpu_family = '$BUILD_CPU'
cpu = '$BUILD_CPU'
endian = 'little'
EOF

meson setup "$WORK/build" "$WORK/mesa" \
    --cross-file="$WORK/cross.txt" \
    --native-file="$WORK/native.txt" \
    -Dbuildtype=release \
    -Dstrip=true \
    -Dplatforms=android \
    -Dplatform-sdk-version="$API" \
    -Dandroid-stub=true \
    -Dgallium-drivers= \
    -Dvideo-codecs= \
    -Dvulkan-drivers=freedreno \
    -Dvulkan-beta=true \
    -Dfreedreno-kmds=kgsl \
    -Degl=disabled \
    -Dandroid-libbacktrace=disabled \
    -Dexpat=disabled \
    -Dtu-version-tag=gn2-8elite \
    > "$WORK/meson.log" || { cat "$WORK/meson.log" >&2; exit 1; }

ninja -C "$WORK/build" src/freedreno/vulkan/libvulkan_freedreno.so \
    > "$WORK/ninja.log" || { grep -B 1 -A 20 "^FAILED:" "$WORK/ninja.log" >&2 || tail -60 "$WORK/ninja.log" >&2; exit 1; }

PKG="$WORK/pkg"
mkdir -p "$PKG/licenses" "$(dirname "$OUTPUT")"
cp "$WORK/build/src/freedreno/vulkan/libvulkan_freedreno.so" "$PKG/"
"$TOOLCHAIN/llvm-strip" --strip-unneeded "$PKG/libvulkan_freedreno.so"
cp "$WORK/mesa/licenses/MIT" "$PKG/licenses/MESA-MIT.txt"
cp "$HERE/turnip-27.0.0-gn2-8elite.patch" "$PKG/licenses/"
cat > "$PKG/meta.json" <<EOF
{
  "schemaVersion": 1,
  "name": "Turnip v27.0.0-GN2 8 Elite",
  "description": "GameNative Turnip $TURNIP_TAG (771e085118) with tools/turnip-8elite/turnip-27.0.0-gn2-8elite.patch, for the Snapdragon 8 Elite.",
  "author": "WoWForeverywhere",
  "packageVersion": "1",
  "vendor": "Mesa",
  "driverVersion": "Mesa 27.0.0-devel gn-771e085118-8elite",
  "minApi": $API,
  "libraryName": "libvulkan_freedreno.so"
}
EOF

"$PYTHON_BIN" - "$PKG" "$OUTPUT" <<'EOF'
import os, sys, zipfile
root, out = sys.argv[1:]
with zipfile.ZipFile(out, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
    files = sorted(
        os.path.relpath(os.path.join(d, f), root)
        for d, _, fs in os.walk(root)
        for f in fs
    )
    for rel in files:
        zi = zipfile.ZipInfo(rel, date_time=(2026, 1, 1, 0, 0, 0))
        zi.compress_type = zipfile.ZIP_DEFLATED
        zi.external_attr = (0o755 if rel.endswith(".so") else 0o644) << 16
        with open(os.path.join(root, rel), "rb") as fh:
            zf.writestr(zi, fh.read())
EOF
echo "Built $OUTPUT"

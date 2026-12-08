#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PR_ROOT="$ROOT/third_party/oonid-pr"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [[ -z "$NDK" || ! -x "$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android28-clang" ]]; then
  echo "Android NDK r27c is required (ANDROID_NDK_HOME)." >&2
  exit 1
fi

# Build from the updated PRoot source rather than packaging the stale ARM64
# binaries stored in the submodule's original JNI directory.
git -C "$PR_ROOT" submodule sync -- vendor/samba
git -C "$PR_ROOT" config --local --replace-all submodule.vendor/samba.url \
  "https://github.com/samba-team/samba.git"
git -C "$PR_ROOT" submodule update --init vendor/samba

# Android's seccomp filter blocks rseq/fchmodat2 in the guest. Keep the ARM64
# syscall table and fallback path in sync with the already-patched ARMv7 build.
python3 "$ROOT/tools/patch-proot-arm32-syscalls.py" "$PR_ROOT"

"$PR_ROOT/scripts/build.sh" --arch=arm64 --ndk-path="$NDK"

# The upstream Rust crate config expects this canonical NDK location.
# Point it at the SDK-managed NDK selected by the workflow, without copying it.
mkdir -p "$PR_ROOT/build/ndk"
ln -sfn "$NDK" "$PR_ROOT/build/ndk/android-ndk-r27c"
# The CLI build also compiles its embedded integration-test executable for Android.
# Install the Rust standard library target explicitly on clean CI runners.
rustup target add aarch64-linux-android
"$PR_ROOT/scripts/build-pr-cli.sh"

NATIVE_OUT="$PR_ROOT/android/proot-engine/src/main/jniLibs/arm64-v8a"
mkdir -p "$NATIVE_OUT"
cp "$PR_ROOT/build/out/arm64/proot" "$NATIVE_OUT/libproot.so"
test -s "$PR_ROOT/build/out/arm64/loader"
cp "$PR_ROOT/build/out/arm64/loader" "$NATIVE_OUT/libproot-loader.so"
test -s "$NATIVE_OUT/libpr-cli.so"
chmod 755 "$NATIVE_OUT"/*.so

READELF="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf"
for binary in "$NATIVE_OUT/libpr-cli.so" "$NATIVE_OUT/libproot.so" "$NATIVE_OUT/libproot-loader.so"; do
  "$READELF" -h "$binary" | grep -Eq 'Class:[[:space:]]+ELF64'
  "$READELF" -h "$binary" | grep -Eq 'Machine:[[:space:]]+AArch64'
done

echo "ARM64 PRoot runtime built and verified in $NATIVE_OUT"

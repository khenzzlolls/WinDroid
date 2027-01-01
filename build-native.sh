#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
  echo "Set ANDROID_NDK_HOME to the installed Android NDK directory." >&2
  exit 1
fi

TOOLCHAIN="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake"
JNI_DIR="$ROOT/app/src/main/jniLibs"

if ! command -v cargo-ndk >/dev/null 2>&1; then
  echo "cargo-ndk is required: cargo install cargo-ndk" >&2
  exit 1
fi
if ! command -v cmake >/dev/null 2>&1; then
  echo "CMake is required and must be available on PATH." >&2
  exit 1
fi

mkdir -p "$JNI_DIR/arm64-v8a"

echo "[1/2] Building Rust core (libcore.so) for arm64-v8a..."
(
  cd "$ROOT/rust"
  cargo ndk -t arm64-v8a -o "$JNI_DIR" build --release
)
if [[ ! -s "$JNI_DIR/arm64-v8a/libcore.so" ]]; then
  echo "Rust build did not produce app/src/main/jniLibs/arm64-v8a/libcore.so." >&2
  exit 1
fi

echo "[2/2] Building C++ JNI module (libwin_cpp.so) for arm64-v8a..."
cmake -S "$ROOT/app/src/main/cpp" -B "$ROOT/build/cpp-android" \
  -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-30 \
  -DCMAKE_BUILD_TYPE=Release
cmake --build "$ROOT/build/cpp-android" --config Release

CPP_LIB="$(find "$ROOT/build/cpp-android" -name 'libwin_cpp.so' -type f -print -quit)"
if [[ -z "$CPP_LIB" ]]; then
  echo "C++ build completed but libwin_cpp.so was not found." >&2
  exit 1
fi
cp "$CPP_LIB" "$JNI_DIR/arm64-v8a/libwin_cpp.so"

echo "Native outputs:"
<<<<<<< HEAD
<<<<<<< HEAD
<<<<<<< HEAD
ls -lh "$JNI_DIR/arm64-v8a/libcore.so" "$JNI_DIR/arm64-v8a/libwin_cpp.so"
=======
ls -lh "$JNI_DIR/arm64-v8a/libcore.so" "$JNI_DIR/arm64-v8a/libwin_cpp.so"
>>>>>>> branch 'main' of https://github.com/khenzzlolls/WinDroid.git
=======
ls -lh "$JNI_DIR/arm64-v8a/libcore.so" "$JNI_DIR/arm64-v8a/libwin_cpp.so"
>>>>>>> branch 'main' of https://github.com/khenzzlolls/WinDroid.git
=======
ls -lh "$JNI_DIR/arm64-v8a/libcore.so" "$JNI_DIR/arm64-v8a/libwin_cpp.so"
>>>>>>> branch 'main' of https://github.com/khenzzlolls/WinDroid.git

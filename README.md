# WinDroid

WinDroid is an Android ARM64 application scaffold for running Windows ARM64 through QEMU and related native components.

**Build status:** Android/NDK build configuration is being brought online. A successful CI run is required before treating the APK as verified. The repository's prebuilt native dependencies are included as ARM64 shared libraries; this workflow does not rebuild third-party binaries from source.

## Build with GitHub Actions

Push to `main`, open a pull request, or run the workflow manually from the Actions tab:

1. GitHub Actions installs Java 17, Android NDK r27c, Rust and CMake.
2. `build-native.sh` builds the project-owned Rust library (`libcore.so`) and C++ JNI library (`libwin_cpp.so`).
3. Gradle builds the ARM64 debug APK.
4. The workflow uploads the APK and the complete ARM64 native-library directory as separate artifacts.

Artifacts are retained for 14 days. They are build outputs, not a signed release APK.

## Local native build

Requirements: Android NDK, Rust, `cargo-ndk`, and CMake.

```bash
cargo install cargo-ndk --locked
export ANDROID_NDK_HOME=/path/to/android-ndk
chmod +x ./build-native.sh
./build-native.sh
```

## Local Android APK build

Requirements: JDK 17 and Android SDK with Android platform 34 and NDK r27c installed.

```bash
chmod +x ./gradlew
./gradlew --no-daemon :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/`.

## Important limitations

- Only ARM64 (`arm64-v8a`) is configured in the Android app.
- The existing third-party `.so` dependencies are packaged, not rebuilt by this repository's native build script.
- VM, GPU, audio, firmware, Windows ISO, and device compatibility still require testing on real Android hardware.
- A successful APK compilation does not prove that Windows boots or that hardware acceleration works.

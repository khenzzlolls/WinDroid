<div align="center">

# WinDroid

### Windows ARM64 virtual machine project for Android

An experimental Android project that brings together QEMU-based virtualisation, native ARM64 components and an Android interface to explore running Windows ARM64 on supported devices.

[![Platform](https://img.shields.io/badge/platform-Android%20ARM64-3DDC84?logo=android&logoColor=white)](#requirements)
[![Language](https://img.shields.io/badge/languages-Kotlin%20%7C%20Rust%20%7C%20C%2B%2B-informational)](#technology-stack)
[![Build](https://github.com/khenzzlolls/WinDroid/actions/workflows/build.yml/badge.svg)](https://github.com/khenzzlolls/WinDroid/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/license-see%20repository-lightgrey)](LICENSE)

</div>

---

## Overview

WinDroid is an experimental Android application project focused on Windows ARM64 virtual machines. It combines an Android front end with native code and supporting shared libraries.

The repository includes application screens for setup, downloads, VM management and VM display, alongside native integration code. The project is under active development: successful compilation does not yet guarantee that a guest operating system will boot or run correctly on every Android device.

## Project goals

- Provide an Android interface for preparing and managing virtual machines.
- Integrate native ARM64 components through the Java Native Interface (JNI).
- Build project-owned Rust and C++ shared libraries for Android ARM64.
- Package the required native shared libraries with the Android application.
- Establish a repeatable CI build using GitHub Actions.

## Current status

**Development / experimental.** The Android ARM64 build pipeline and native integration are being prepared and tested.

| Area | Current scope |
| --- | --- |
| Android app | Kotlin-based application module |
| Native Rust | Builds the project-owned `libcore.so` library |
| Native C++ | Builds the project-owned `libwin_cpp.so` JNI library |
| Third-party native libraries | Existing ARM64 `.so` dependencies are packaged; they are not all rebuilt from source |
| CI | GitHub Actions workflow for native libraries and a debug APK |
| Runtime compatibility | Requires testing on physical Android devices |

Do not treat the project as production-ready until the workflow passes and VM boot, input, display, storage, networking and device compatibility have been tested.

## Requirements

### Build environment

- JDK 17
- Android SDK Platform 34
- Android NDK r27c
- CMake 3.22.1
- Rust stable toolchain
- Rust target `aarch64-linux-android`
- `cargo-ndk`
- Git

### Target

The current Android Gradle configuration targets **ARM64 (`arm64-v8a`)**. Other Android ABIs are not configured.

## Build with GitHub Actions

The workflow is located at [`.github/workflows/build.yml`](.github/workflows/build.yml).

It is configured to run on pushes and pull requests targeting `main`, and can also be started manually from the repository's **Actions** tab.

The workflow is intended to:

1. Check out the repository.
2. Set up JDK 17 and Android NDK r27c.
3. Install the Rust ARM64 Android target and `cargo-ndk`.
4. Build the project-owned Rust and C++ native libraries.
5. Verify the expected ARM64 shared libraries.
6. Build the Android debug APK with Gradle.
7. Upload the APK and ARM64 native libraries as workflow artifacts.

Open [GitHub Actions](https://github.com/khenzzlolls/WinDroid/actions) to inspect logs and results. A workflow being queued or running is not a successful build. Downloadable artifacts are available only after the corresponding job succeeds.

## Build locally

### 1. Build native libraries

Install the requirements listed above, then configure the Android NDK path.

```bash
export ANDROID_NDK_HOME=/path/to/android-ndk
cargo install cargo-ndk --locked
chmod +x ./build-native.sh
./build-native.sh
```

The script is intended to produce:

- `app/src/main/jniLibs/arm64-v8a/libcore.so`
- `app/src/main/jniLibs/arm64-v8a/libwin_cpp.so`

### 2. Build the Android debug APK

With JDK 17 and the required Android SDK components installed:

```bash
chmod +x ./gradlew
./gradlew --no-daemon :app:assembleDebug
```

The expected output directory is:

```text
app/build/outputs/apk/debug/
```

The debug APK is for development and testing. It is not a signed production release.

## Technology stack

| Technology | Role |
| --- | --- |
| Kotlin | Android application and UI |
| Rust | Project-owned native core library |
| C / C++ | Native integration and JNI components |
| CMake | Native C/C++ build configuration |
| JNI | Bridge between Android/Kotlin and native code |
| Gradle | Android application build |
| GitHub Actions | Continuous integration and build artifacts |

## Repository layout

```text
.
├── .github/
│   └── workflows/
│       └── build.yml
├── app/
│   ├── src/main/
│   │   ├── cpp/             # C/C++ and CMake sources
│   │   ├── java/            # Kotlin application sources
│   │   └── jniLibs/
│   │       └── arm64-v8a/   # Android ARM64 shared libraries
│   └── build.gradle.kts
├── rust/
│   ├── Cargo.toml
│   └── src/
├── build-native.sh
├── build.gradle.kts
├── settings.gradle.kts
└── gradle.properties
```

## Important notes

- WinDroid is an experimental virtualisation project, not a Windows distribution.
- You must provide and use Windows installation media and licences that you are legally entitled to use.
- Windows, firmware, QEMU and other third-party components remain subject to their respective licences.
- The native build script builds the project-owned Rust and C++ libraries. It does not automatically rebuild every prebuilt third-party `.so` dependency.
- Performance and compatibility depend on the Android device, kernel, Android version, available memory, storage and native dependencies.
- A successful APK build does not prove that Windows can boot or that acceleration, networking, audio or peripherals work.

## Contributing

Contributions, bug reports and technical improvements are welcome.

Before submitting a change:

1. Keep changes scoped and explain their purpose.
2. Check for unresolved merge-conflict markers.
3. Build the native ARM64 libraries where possible.
4. Run the GitHub Actions workflow and include relevant failure logs when reporting a build issue.
5. Do not commit private keys, credentials, proprietary firmware or unlicensed operating-system images.

Use [GitHub Issues](https://github.com/khenzzlolls/WinDroid/issues) for bug reports and feature discussions.

## Disclaimer

WinDroid is an independent community project and is not affiliated with, endorsed by, or supported by Microsoft. Windows is a trademark of Microsoft Corporation. All third-party names and trademarks belong to their respective owners.

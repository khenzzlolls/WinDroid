<div align="center">

# WinDroid

**Explore Windows ARM64 virtualisation on Android.**

An experimental Android application project combining Kotlin, Rust, C/C++ and QEMU-related native components to investigate running Windows ARM64 virtual machines on supported Android devices.

<p>
  <a href="https://github.com/khenzzlolls/WinDroid/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/khenzzlolls/WinDroid/build.yml?branch=main&style=for-the-badge&label=CI" alt="CI status"></a>
  <img src="https://img.shields.io/badge/Android-ARM64-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android ARM64">
  <img src="https://img.shields.io/badge/Stage-Experimental-orange?style=for-the-badge" alt="Experimental">
</p>

[Overview](#overview) · [Features](#project-focus) · [Build](#build) · [Architecture](#architecture) · [Contributing](#contributing)

</div>

---

## Overview

WinDroid is an experimental Android project focused on managing and exploring Windows ARM64 virtual machines from an Android device. The application combines Android UI components with native libraries and JNI integration.

The goal is to provide a single Android-facing project for VM setup, downloads, management and display, while keeping performance-sensitive components in native code.

> **Project status:** Experimental. Build infrastructure and native integration are still being developed. An APK compiling successfully does not mean Windows can already boot or run reliably.

## Project focus

- **Android interface** — application screens for setup, downloads and VM interaction.
- **Native integration** — connect Kotlin and native components through JNI.
- **Rust core** — build the project-owned `libcore.so` library for Android ARM64.
- **C/C++ components** — build the project-owned `libwin_cpp.so` library using CMake.
- **ARM64 packaging** — package native shared libraries under Android's `arm64-v8a` ABI.
- **Automated builds** — use GitHub Actions to build and publish development artifacts.

Features listed here describe the repository's development goals and build components; they are not a claim that every VM feature is complete or working.

## Development status

| Component | Status / scope |
| --- | --- |
| Android application | Kotlin application module is present |
| Rust native library | Build configured for `libcore.so` |
| C/C++ native library | Build configured for `libwin_cpp.so` |
| Native dependencies | ARM64 shared-library directory is present; not every third-party library is built from source here |
| CI pipeline | GitHub Actions workflow is configured for native libraries and a debug APK |
| Windows guest boot | Not yet confirmed across supported devices |
| Hardware acceleration and peripherals | Device-dependent; requires validation |

Check the [Actions page](https://github.com/khenzzlolls/WinDroid/actions) for the latest build result. Only a completed successful workflow should be considered a passing CI build.

## Architecture

At a high level, the project is organised into three layers:

```text
┌──────────────────────────────────────┐
│          Android application         │
│        Kotlin · Activities · UI      │
├──────────────────────────────────────┤
│          Native interface            │
│                 JNI                  │
├───────────────────┬──────────────────┤
│     Rust core     │    C / C++       │
│    libcore.so     │   libwin_cpp.so  │
├───────────────────┴──────────────────┤
│   ARM64 native dependencies / VM     │
│       components and integration     │
└──────────────────────────────────────┘
```

This is a conceptual overview of the intended integration, not a guarantee that every layer is fully implemented or operational.

## Requirements

### Target device

- Android device using the **ARM64 (`arm64-v8a`)** ABI.
- Android version compatible with the app's configured minimum SDK.
- Sufficient available memory and storage for the application and any guest OS files.
- VM compatibility depends on the device's processor, Android kernel and native dependencies.

### Development environment

- JDK 17
- Android SDK Platform 34
- Android NDK r27c
- CMake 3.22.1
- Rust stable
- Rust target `aarch64-linux-android`
- `cargo-ndk`
- Gradle 8.13 (for the documented local Gradle command)

## Build

### Option 1 — GitHub Actions

The repository includes an automated workflow at [`.github/workflows/build.yml`](.github/workflows/build.yml).

1. Open the [Actions tab](https://github.com/khenzzlolls/WinDroid/actions).
2. Select **Build WinDroid Android ARM64**.
3. Choose **Run workflow** when manual execution is available.
4. Open the latest run and inspect the job logs.
5. When the workflow succeeds, download the generated artifacts from that run.

The workflow is intended to build the Rust and C++ native libraries, verify the ARM64 outputs, assemble a debug APK and upload the resulting artifacts. A queued or running workflow is not a successful build.

### Option 2 — Build native libraries locally

Install the native build requirements, then set the Android NDK location:

```bash
export ANDROID_NDK_HOME=/path/to/android-ndk
cargo install cargo-ndk --locked
chmod +x ./build-native.sh
./build-native.sh
```

Expected project-owned native outputs:

```text
app/src/main/jniLibs/arm64-v8a/libcore.so
app/src/main/jniLibs/arm64-v8a/libwin_cpp.so
```

### Build the Android debug APK

With JDK 17, Android SDK components and Gradle 8.13 installed:

```bash
gradle --no-daemon :app:assembleDebug
```

Expected output directory:

```text
app/build/outputs/apk/debug/
```

This is a development build, not a signed production release.

## Technology stack

| Technology | Purpose |
| --- | --- |
| Kotlin | Android application and UI |
| Rust | Project-owned native core |
| C / C++ | Native functionality and JNI integration |
| JNI | Communication between Kotlin and native code |
| CMake | C/C++ build configuration |
| Cargo / cargo-ndk | Rust dependency and Android native builds |
| Gradle | Android application build system |
| GitHub Actions | Continuous integration and build artifacts |

## Repository structure

```text
WinDroid/
├── .github/
│   └── workflows/
│       └── build.yml       # CI build workflow
├── app/
│   ├── src/main/
│   │   ├── cpp/            # C/C++ sources and CMake
│   │   ├── java/           # Kotlin application sources
│   │   └── jniLibs/
│   │       └── arm64-v8a/  # ARM64 shared libraries
│   └── build.gradle.kts
├── rust/
│   ├── Cargo.toml
│   └── src/                # Rust source code
├── build-native.sh         # Native build entry point
├── build.gradle.kts
├── settings.gradle.kts
└── gradle.properties
```

## Legal and compatibility notes

- WinDroid is **not** a Windows distribution. Windows installation media and any required licence must be obtained legally by the user.
- Windows is a Microsoft product. WinDroid is an independent project and is not affiliated with, endorsed by or supported by Microsoft.
- Third-party libraries, firmware and other components remain subject to their own licences and terms.
- The native build script builds the project-owned Rust and C++ libraries; it does not rebuild every precompiled third-party `.so` dependency.
- Performance and compatibility vary by device, Android version, kernel, memory, storage and native dependencies.
- Successful compilation alone does not verify guest boot, acceleration, graphics, networking, audio, input or peripheral support.

## Contributing

Issues, testing reports and code contributions are welcome.

When reporting a problem, include the affected device/Android version where relevant, the steps to reproduce it and the relevant build or runtime logs. Avoid sharing personal data, credentials, copyrighted OS images or proprietary firmware.

1. Fork the repository.
2. Create a focused branch for your change.
3. Make and test the change where possible.
4. Open a pull request with a clear description and test results.

Use [Issues](https://github.com/khenzzlolls/WinDroid/issues) for bugs and feature discussions.

## Disclaimer

WinDroid is provided as an experimental software project. No guarantee is made that it will work on a particular device or that a Windows guest will boot. All trademarks and third-party product names belong to their respective owners.

<div align="center">

**WinDroid · Android ARM64 Virtualisation**

</div>

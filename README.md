# WinDroid

**Windows ARM64 virtualisation experiments, built around Android.**

WinDroid is an experimental Android project exploring the integration of Kotlin, Rust, C/C++ and native virtualisation components to manage Windows ARM64 virtual machines on Android devices.

<p align="center">
  <a href="https://github.com/khenzzlolls/WinDroid/actions/workflows/build.yml">
    <img src="https://img.shields.io/github/actions/workflow/status/khenzzlolls/WinDroid/build.yml?branch=main&label=build&logo=githubactions&logoColor=white" alt="Build status">
  </a>
  <img src="https://img.shields.io/badge/platform-Android%20ARM64-3DDC84?logo=android&logoColor=white" alt="Android ARM64">
  <img src="https://img.shields.io/badge/status-experimental-orange" alt="Experimental">
</p>

---

## About

The project brings Android application code and native components together through JNI. Its current development work focuses on the Android app, project-owned Rust and C/C++ libraries, and ARM64 build automation.

**WinDroid is experimental.** A successful APK build does not mean that a Windows virtual machine can already boot or run correctly.

## Project components

| Area | Role |
| --- | --- |
| Kotlin | Android application |
| JNI | Kotlin-to-native interface |
| Rust | Project-owned native core (`libcore.so`) |
| C / C++ | Native component (`libwin_cpp.so`) |
| CMake and Cargo | Native build tooling |
| GitHub Actions | Automated build workflow |

## Build

The CI workflow is defined in [`.github/workflows/build.yml`](.github/workflows/build.yml).

To check the latest build or download available artifacts, open the [GitHub Actions page](https://github.com/khenzzlolls/WinDroid/actions).

### Build requirements

- JDK 17
- Android SDK Platform 34
- Android NDK r27c
- CMake 3.22.1
- Rust stable with the `aarch64-linux-android` target
- `cargo-ndk`
- Gradle 8.13

### Build native libraries

Set `ANDROID_NDK_HOME` to your Android NDK directory, then run:

```bash
cargo install cargo-ndk --locked
chmod +x ./build-native.sh
./build-native.sh
```

The script is intended to produce:

```text
app/src/main/jniLibs/arm64-v8a/
├── libcore.so
└── libwin_cpp.so
```

### Build the debug APK

With the Android SDK configured and Gradle 8.13 available:

```bash
gradle --no-daemon :app:assembleDebug
```

The APK is generated under `app/build/outputs/apk/debug/`. This is a development build, not a production release.

## Repository layout

```text
WinDroid/
├── .github/workflows/   # GitHub Actions
├── app/                 # Android application
│   └── src/main/
│       ├── cpp/         # C/C++ sources
│       ├── java/        # Kotlin sources
│       └── jniLibs/     # Packaged native libraries
├── rust/                # Rust native core
├── build-native.sh      # Native build script
├── build.gradle.kts
└── settings.gradle.kts
```

## Current status

WinDroid is under active development. Native build configuration and Android integration are being worked on; Windows guest boot and runtime compatibility have not been established across devices.

Check the [latest workflow run](https://github.com/khenzzlolls/WinDroid/actions) for build results. Do not treat a queued or in-progress run as a passing build.

## Contributing

Bug reports, testing feedback and code contributions are welcome. When opening an issue, include relevant logs, reproduction steps and device/Android details where applicable. Do not upload credentials, personal data, proprietary firmware or copyrighted operating-system images.

- [Report a bug or request a feature](https://github.com/khenzzlolls/WinDroid/issues)
- [View source code](https://github.com/khenzzlolls/WinDroid)

## Disclaimer

WinDroid is an independent experimental project and is not affiliated with, endorsed by or supported by Microsoft. Windows is a Microsoft product; users are responsible for obtaining legitimate installation media and complying with its licence. Third-party components remain subject to their respective licences.

---

<p align="center">
  <strong>Created by <a href="https://github.com/khenzzlolls">Khenz</a></strong><br>
  <sub>WinDroid · Android ARM64 virtualisation research</sub>
</p>

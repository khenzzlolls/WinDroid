# WinDroid

Menjalankan Windows ARM64 dari ISO di Android ARM64 lewat QEMU (tanpa root).

**Status: kerangka awal, belum diuji. Binary QEMU belum disertakan.**

## Yang harus disediakan
1. QEMU untuk Android ARM64 beserta library pendukungnya.
2. ISO Windows 11 ARM64 resmi.
3. Firmware UEFI AArch64 (EDK2).
4. Keymap QEMU dan aplikasi VNC viewer.

## Build native
Set `ANDROID_NDK_HOME`, install `cargo-ndk` dan CMake, lalu jalankan `./build-native.sh`.

## Batasan
Emulasi TCG dapat sangat lambat. Kebutuhan RAM, penyimpanan, dan kompatibilitas perangkat bergantung pada konfigurasi. Proyek ini masih tahap pengembangan dan belum diuji secara menyeluruh.

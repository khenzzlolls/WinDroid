//! libcore.so: menjalankan mode exe atau mesin virtual sebagai proses terpisah.
//! Build: cargo ndk -t arm64-v8a -o ../app/src/main/jniLibs build --release

use jni::objects::{JObject, JString};
use jni::sys::{jboolean, jint, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::fs::{self, File};
use std::os::unix::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::Mutex;

static CHILD: Mutex<Option<Child>> = Mutex::new(None);

fn running(slot: &mut Option<Child>) -> bool {
    matches!(slot.as_mut().map(|c| c.try_wait()), Some(Ok(None)))
}

fn stop(slot: &mut Option<Child>) -> bool {
    if !running(slot) {
        slot.take();
        return false;
    }
    if let Some(mut c) = slot.take() {
        // Request a normal QEMU shutdown first so disk and UEFI writes can flush.
        unsafe { libc::killpg(c.id() as i32, libc::SIGTERM) };
        let deadline = std::time::Instant::now() + std::time::Duration::from_secs(8);
        loop {
            match c.try_wait() {
                Ok(Some(_)) => return true,
                Ok(None) if std::time::Instant::now() < deadline => {
                    std::thread::sleep(std::time::Duration::from_millis(100));
                }
                _ => break,
            }
        }
        unsafe { libc::killpg(c.id() as i32, libc::SIGKILL) };
        let _ = c.wait();
    }
    true
}

fn spawn_command(
    executable: &str,
    arguments: &[String],
    work_dir: &str,
    log_path: &str,
    library_path: &str,
) -> Option<Child> {
    let log = File::create(log_path).ok()?;
    let mut command = Command::new(executable);
    command
        .args(arguments)
        .current_dir(work_dir)
        .stdout(Stdio::from(log.try_clone().ok()?))
        .stderr(Stdio::from(log))
        .process_group(0);
    if !library_path.is_empty() {
        command.env("LD_LIBRARY_PATH", library_path);
    }
    command.spawn().ok()
}

/// Cari folder x64 milik DXVK, lalu salin d3d11.dll dan dxgi.dll ke system32.
fn install_dxvk(dir: &Path, prefix: &str) -> Option<()> {
    let x64: PathBuf = fs::read_dir(dir).ok()?.flatten().map(|e| e.path().join("x64")).find(|p| p.is_dir())?;
    let system32 = Path::new(prefix).join("drive_c/windows/system32");
    fs::create_dir_all(&system32).ok()?;
    for dll in ["d3d11.dll", "dxgi.dll"] {
        fs::copy(x64.join(dll), system32.join(dll)).ok()?;
    }
    Some(())
}

fn kvm_available() -> bool {
    let path = b"/dev/kvm\0";
    let fd = unsafe {
        libc::open(
            path.as_ptr() as *const libc::c_char,
            libc::O_RDWR | libc::O_CLOEXEC,
        )
    };
    if fd < 0 {
        return false;
    }
    const KVM_GET_API_VERSION: libc::c_ulong = 0xAE00;
    let version = unsafe { libc::ioctl(fd, KVM_GET_API_VERSION as _) };
    unsafe { libc::close(fd); }
    version == 12
}

fn qemu_help(qemu: &str, args: &[&str]) -> String {
    Command::new(qemu)
        .args(args)
        .output()
        .map(|out| {
            let mut value = String::from_utf8_lossy(&out.stdout).into_owned();
            value.push_str(&String::from_utf8_lossy(&out.stderr));
            value
        })
        .unwrap_or_default()
}

fn command(v: &serde_json::Value) -> Option<(Command, String)> {
    let get = |k: &str| v.get(k)?.as_str().map(String::from);
    let work = get("work_dir")?;
    fs::create_dir_all(&work).ok()?;

    if get("mode")? == "vm" {
        let disk = format!("{work}/disk.img");
        if !Path::new(&disk).exists() {
            // Kapasitas virtual mengikuti ruang kosong HP, dengan cadangan 5 GB
            // untuk Android. File raw dibuat sparse agar ruang fisik terpakai bertahap.
            let disk_gb = v.get("disk_size_gb")
                .and_then(serde_json::Value::as_u64)
                .unwrap_or(10)
                .clamp(10, 64);
            File::create(&disk).ok()?.set_len(disk_gb << 30).ok()?;
        }

        // Profil awal konservatif untuk perangkat Android dengan RAM terbatas.
        // Nilai dari konfigurasi dibatasi agar tidak meminta resource ekstrem.
        let memory_mb = v.get("memory_mb")
            .and_then(serde_json::Value::as_u64)
            .unwrap_or(768)
            .clamp(768, 1536);
        let cpus = v.get("cpus")
            .and_then(serde_json::Value::as_u64)
            .unwrap_or(2)
            .clamp(1, 4);
        let smp = format!("{cpus}");
        let memory = format!("{memory_mb}");

        let shared = get("shared_dir")?;
        fs::create_dir_all(&shared).ok()?;

        // Probe the actual QEMU build and Android host before enabling a GPU device.
        // A Vulkan guest device is enabled only when the Android-side probe passed,
        // QEMU advertises Venus + blob support, EGL is present, and a render node opens.
        // Otherwise use ramfb rather than launching QEMU with unsupported options.
        let qemu_path = get("vm_path")?;
        let device_help = qemu_help(&qemu_path, &["-device", "help"]);
        let display_help = qemu_help(&qemu_path, &["-display", "help"]);
        let has_device = |name: &str| {
            device_help.lines().any(|line| {
                line.contains(&format!("\"{name}\"")) || line.trim().starts_with(name)
            })
        };
        let gl_device = if has_device("virtio-vga-gl") {
            Some("virtio-vga-gl")
        } else if has_device("virtio-gpu-gl-pci") {
            Some("virtio-gpu-gl-pci")
        } else {
            None
        };
        let render_node = std::fs::OpenOptions::new()
            .read(true)
            .write(true)
            .open("/dev/dri/renderD128")
            .is_ok();
        let egl_available = display_help.contains("egl-headless");
        let vulkan_options = qemu_help(&qemu_path, &["-device", "virtio-gpu-gl,help"]);
        let android_vulkan_probe = v.get("gpu_probe_passed")
            .and_then(serde_json::Value::as_bool)
            .unwrap_or(false);
        let venus_available = has_device("virtio-gpu-gl")
            && vulkan_options.contains("venus")
            && vulkan_options.contains("blob");
        let vulkan_enabled = android_vulkan_probe && venus_available && egl_available && render_node;
        let virgl_enabled = !vulkan_enabled && gl_device.is_some() && egl_available && render_node;
        let graphics_report = if vulkan_enabled {
            "Vulkan: QEMU Venus + blob selected after host probe. Windows guest Vulkan driver compatibility still must be verified.".to_string()
        } else if virgl_enabled {
            "3D: VirGL/EGL selected. Vulkan guest acceleration is unavailable; Windows guest 3D driver still must be verified.".to_string()
        } else {
            format!(
                "3D: ramfb fallback (GL device={}, EGL={}, Android Vulkan probe={}, Venus/blob={}, render node={}). Vulkan is not active.",
                gl_device.is_some(), egl_available, android_vulkan_probe, venus_available, render_node
            )
        };
        let _ = fs::write(format!("{work}/graphics_backend.txt"), graphics_report);

        let audio_help = qemu_help(&qemu_path, &["-audiodev", "help"]);
        let audio_backend = ["opensles", "aaudio", "sdl", "alsa", "pa"]
            .iter()
            .find(|backend| audio_help.contains(**backend))
            .copied();
        let hda_device = if has_device("intel-hda") {
            Some("intel-hda")
        } else if has_device("ich9-intel-hda") {
            Some("ich9-intel-hda")
        } else {
            None
        };
        let hda_codec = has_device("hda-duplex");
        let audio_enabled = audio_backend.is_some() && hda_device.is_some() && hda_codec;
        let audio_report = if audio_enabled {
            format!("Audio guest aktif: backend {} + {} + hda-duplex.", audio_backend.unwrap(), hda_device.unwrap())
        } else {
            format!("Audio guest belum aktif (backend={}, HDA={}, codec={}). QEMU build perlu backend audio Android dan HDA.", audio_backend.unwrap_or("tidak tersedia"), hda_device.is_some(), hda_codec)
        };
        let _ = fs::write(format!("{work}/audio_backend.txt"), audio_report);

        let use_kvm = kvm_available();
        let mut c = Command::new(&qemu_path);
        if use_kvm {
            c.args(["-M", "virt,gic-version=host", "-cpu", "host", "-accel", "kvm"]);
        } else {
            c.args(["-M", "virt", "-cpu", "max,pauth=off", "-accel", "tcg,thread=multi"]);
        }
        c.args(["-smp", &smp, "-m", &memory]);

        // Support both a single-file UEFI image and split EDK2 CODE/VARS firmware.
        // A private writable VARS copy preserves each VM's UEFI settings.
        if let (Some(code), Some(vars)) = (get("firmware_code_path"), get("firmware_vars_path")) {
            if Path::new(&code).is_file() && Path::new(&vars).is_file() {
                let vars_copy = format!("{work}/uefi_vars.fd");
                if !Path::new(&vars_copy).exists() {
                    fs::copy(&vars, &vars_copy).ok()?;
                }
                c.args(["-drive", &format!("if=pflash,format=raw,unit=0,readonly=on,file={code}")])
                    .args(["-drive", &format!("if=pflash,format=raw,unit=1,file={vars_copy}")]);
            } else {
                c.args(["-bios", &get("firmware_path")?]);
            }
        } else {
            c.args(["-bios", &get("firmware_path")?]);
        }
        if vulkan_enabled {
            c.args(["-device", "virtio-gpu-gl,hostmem=256M,blob=true,venus=true"])
                .args(["-display", "egl-headless,gl=on"]);
        } else if virgl_enabled {
            c.args(["-device", gl_device.unwrap_or("virtio-vga-gl")])
                .args(["-display", "egl-headless,gl=on"]);
        } else {
            c.args(["-device", "ramfb"]);
        }
        c.args(["-device", "qemu-xhci", "-device", "usb-kbd", "-device", "usb-tablet"])
            .args(["-drive", &format!("if=none,id=cd,media=cdrom,readonly=on,file={}", get("iso_path")?)])
            .args(["-device", "usb-storage,drive=cd"])
            .args(["-drive", &format!("if=none,id=hd,format=raw,cache=writeback,aio=threads,file={disk}")])
            .args(["-device", "nvme,drive=hd,serial=winddroid"])
            // Shared Android folder is exposed as a writable virtual FAT disk.
            // Do not modify the host folder from Android while the VM is running.
            .args(["-drive", &format!("file=fat:rw:{shared},if=none,id=shared")])
            .args(["-device", "usb-storage,drive=shared"])
            // User-mode NAT: Windows gets outbound internet through Android.
            // E1000 has an inbox Windows driver; no separate virtio-net driver is required.
            .args(["-netdev", "user,id=net0"])
            .args(["-device", "e1000,netdev=net0"]);
        if audio_enabled {
            c.args(["-audiodev", &format!("{},id=audio0", audio_backend.unwrap())])
                .args(["-device", hda_device.unwrap()])
                .args(["-device", "hda-duplex,audiodev=audio0"]);
        }
        c.args(["-vnc", "127.0.0.1:0"]);
        Some((c, work))
    } else {
        let runtime = get("runtime_dir")?;
        install_dxvk(&Path::new(&runtime).join("dxvk"), &work);
        let mut c = Command::new(get("box64_path")?);
        c.arg(format!("{runtime}/bin/wine64"))
            .arg(get("exe_path")?)
            .env("WINEPREFIX", &work)
            .env("HOME", &work)
            .env("WINEDLLOVERRIDES", "d3d11,dxgi=n,b");
        Some((c, work))
    }
}

fn spawn(json: &str) -> Option<Child> {
    let v: serde_json::Value = serde_json::from_str(json).ok()?;
    let (mut c, work) = command(&v)?;
    let log = File::create(format!("{work}/last_run.log")).ok()?;
    c.stdout(Stdio::from(log.try_clone().ok()?))
        .stderr(Stdio::from(log))
        .process_group(0)
        .spawn()
        .ok()
}

fn flag(b: bool) -> jboolean {
    if b { JNI_TRUE } else { JNI_FALSE }
}

fn text(env: &mut JNIEnv, s: &JString) -> Option<String> {
    env.get_string(s).ok().map(Into::into)
}

/// Compute the guest RAM budget from Android's live memory report.
/// Loose limits so 4-6 GB phones can try to boot the VM.
fn recommended_guest_ram_mb(total_mb: i32, available_mb: i32) -> i32 {
    let total = i64::from(total_mb.max(0));
    let available = i64::from(available_mb.max(0));
    if total < 3000 || available < 2560 {
        return 0;
    }
    // Reserve 1.5 GiB for Android and other host apps; cap the guest at 2 GiB.
    let by_available = available - 1536;
    let by_total = (total * 35) / 100;
    by_available.min(by_total).clamp(1024, 2048) as i32
}

#[no_mangle]
pub extern "system" fn Java_com_windroid_app_NativeBridge_recommendedGuestRamMb(
    _env: JNIEnv,
    _this: JObject,
    total_mb: jint,
    available_mb: jint,
) -> jint {
    recommended_guest_ram_mb(total_mb, available_mb)
}

#[cfg(test)]
mod resource_policy_tests {
    use super::recommended_guest_ram_mb;

    #[test]
    fn ram_budget_uses_percentage_of_total_memory() {
        assert_eq!(recommended_guest_ram_mb(4096, 3000), 1433);
    }

    #[test]
    fn ram_budget_respects_available_memory_reserve() {
        assert_eq!(recommended_guest_ram_mb(4096, 1000), 0);
        assert_eq!(recommended_guest_ram_mb(8192, 2500), 0);
        assert_eq!(recommended_guest_ram_mb(8192, 2560), 1024);
    }

    #[test]
    fn ram_budget_rejects_low_memory_and_caps_large_hosts() {
        assert_eq!(recommended_guest_ram_mb(2800, 2000), 0);
        assert_eq!(recommended_guest_ram_mb(8192, 6000), 2048);
    }
}

/// Launch an already-configured QEMU command from Kotlin. Kotlin owns VM policy
/// and device selection; Rust owns the long-running process and its process group.
#[no_mangle]
pub extern "system" fn Java_com_windroid_app_NativeBridge_launchCommand(
    mut env: JNIEnv,
    _this: JObject,
    executable: JString,
    arguments: jni::objects::JObjectArray,
    work_dir: JString,
    log_path: JString,
    library_path: JString,
    environment: jni::objects::JObjectArray,
) -> jboolean {
    let (Some(executable), Some(work_dir), Some(log_path), Some(library_path)) = (
        text(&mut env, &executable),
        text(&mut env, &work_dir),
        text(&mut env, &log_path),
        text(&mut env, &library_path),
    ) else {
        return JNI_FALSE;
    };

    let Ok(length) = env.get_array_length(&arguments) else {
        return JNI_FALSE;
    };
    let mut args = Vec::with_capacity(length as usize);
    for index in 0..length {
        let Ok(value) = env.get_object_array_element(&arguments, index) else {
            return JNI_FALSE;
        };
        let value = JString::from(value);
        let Ok(value) = env.get_string(&value) else {
            return JNI_FALSE;
        };
        args.push(String::from(value));
    }

    let Ok(env_length) = env.get_array_length(&environment) else {
        return JNI_FALSE;
    };
    let mut env_pairs = Vec::with_capacity(env_length as usize);
    for index in 0..env_length {
        let Ok(value) = env.get_object_array_element(&environment, index) else {
            return JNI_FALSE;
        };
        let value = JString::from(value);
        let Ok(value) = env.get_string(&value) else {
            return JNI_FALSE;
        };
        env_pairs.push(String::from(value));
    }

    let Ok(mut slot) = CHILD.lock() else {
        return JNI_FALSE;
    };
    stop(&mut slot);
    let log = match File::create(&log_path) {
        Ok(file) => file,
        Err(_) => return JNI_FALSE,
    };
    let mut command = Command::new(&executable);
    command
        .args(&args)
        .current_dir(&work_dir)
        .stdout(Stdio::from(match log.try_clone() { Ok(f) => f, Err(_) => return JNI_FALSE }))
        .stderr(Stdio::from(log))
        .process_group(0);
    if !library_path.is_empty() {
        command.env("LD_LIBRARY_PATH", &library_path);
    }
    for pair in env_pairs {
        if let Some((key, value)) = pair.split_once('=') {
            command.env(key, value);
        }
    }
    *slot = command.spawn().ok();
    flag(slot.is_some())
}

/// Check real KVM availability without root: opening /dev/kvm is not enough;
/// KVM_GET_API_VERSION must return the kernel ABI version 12.
#[no_mangle]
pub extern "system" fn Java_com_windroid_app_NativeBridge_kvmAvailable(
    _env: JNIEnv,
    _this: JObject,
) -> jboolean {
    let path = b"/dev/kvm\0";
    let fd = unsafe { libc::open(path.as_ptr() as *const libc::c_char, libc::O_RDWR | libc::O_CLOEXEC) };
    if fd < 0 { return JNI_FALSE; }
    const KVM_GET_API_VERSION: libc::c_ulong = 0xAE00;
    let version = unsafe { libc::ioctl(fd, KVM_GET_API_VERSION as _) };
    unsafe { libc::close(fd); }
    flag(version == 12)
}

#[no_mangle]
pub extern "system" fn Java_com_windroid_app_NativeBridge_launch(mut env: JNIEnv, _this: JObject, config: JString) -> jboolean {
    let Some(json) = text(&mut env, &config) else { return JNI_FALSE };
    let Ok(mut slot) = CHILD.lock() else { return JNI_FALSE };
    stop(&mut slot);
    *slot = spawn(&json);
    flag(slot.is_some())
}

#[no_mangle]
pub extern "system" fn Java_com_windroid_app_NativeBridge_extract(mut env: JNIEnv, _this: JObject, archive: JString, dest: JString) -> jboolean {
    let (Some(a), Some(d)) = (text(&mut env, &archive), text(&mut env, &dest)) else { return JNI_FALSE };
    let ok = File::open(a)
        .and_then(|f| tar::Archive::new(flate2::read::GzDecoder::new(f)).unpack(d))
        .is_ok();
    flag(ok)
}

#[no_mangle]
pub extern "system" fn Java_com_windroid_app_NativeBridge_kill(_env: JNIEnv, _this: JObject) -> jboolean {
    flag(CHILD.lock().map(|mut s| stop(&mut s)).unwrap_or(false))
}

#[no_mangle]
pub extern "system" fn Java_com_windroid_app_NativeBridge_isRunning(_env: JNIEnv, _this: JObject) -> jboolean {
    flag(CHILD.lock().map(|mut s| running(&mut s)).unwrap_or(false))
}

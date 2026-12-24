//! Remount partisi sistem dan tulis file sistem dengan aman. Semua butuh UID 0.
use std::ffi::CString;
use std::fs::{self, File, Metadata, OpenOptions};
use std::io::{self, Write};
use std::os::fd::AsRawFd;
use std::os::unix::ffi::OsStrExt;
use std::os::unix::fs::{fchown, MetadataExt, OpenOptionsExt};
use std::path::{Path, PathBuf};

const PARTITIONS: &[&str] = &["/", "/system", "/system_ext", "/vendor", "/product", "/odm"];
const BACKUP: &str = ".nsfile.bak";
const MODULE_HINT: &str = "Alternatif tanpa mengubah partisi: modul Magisk/KernelSU/APatch berisi system.prop.";

pub struct Mount {
    pub point: String,
    pub fstype: String,
    pub readonly: bool,
    options: Vec<String>,
}

fn fail(message: impl Into<String>) -> io::Error {
    io::Error::other(message.into())
}

fn cstr(p: &Path) -> io::Result<CString> {
    CString::new(p.as_os_str().as_bytes()).map_err(io::Error::other)
}

pub fn is_system(path: &str) -> bool {
    path == "/build.prop" || path == "/default.prop"
        || PARTITIONS.iter().skip(1).any(|p| Path::new(path).starts_with(p))
}

/// su sering memberi namespace mount terisolasi; pindah ke milik init supaya perubahan berlaku global.
/// Harus dipanggil selagi proses masih satu thread.
pub fn enter_global_mounts() {
    if unsafe { libc::geteuid() } != 0 { return; }
    if let Ok(f) = File::open("/proc/1/ns/mnt") {
        unsafe { libc::syscall(libc::SYS_setns, f.as_raw_fd(), libc::CLONE_NEWNS) };
    }
}

fn need_root() -> io::Result<()> {
    if unsafe { libc::geteuid() } != 0 {
        return Err(fail("Butuh root (UID 0). ADB shell saja tidak cukup."));
    }
    Ok(())
}

/// Mount yang menampung `path`: titik terpanjang; bila sama, entri terakhir (paling atas) menang.
pub fn find_mount(table: &str, path: &Path) -> Option<Mount> {
    table.lines().filter_map(|l| {
        let mut f = l.split_whitespace().skip(1);
        let point = f.next()?.replace("\\040", " ");
        let fstype = f.next()?.to_string();
        let options: Vec<String> = f.next()?.split(',').map(String::from).collect();
        path.starts_with(&point)
            .then(|| Mount { readonly: options.iter().any(|o| o == "ro"), point, fstype, options })
    }).max_by_key(|m| m.point.len())
}

fn current(path: &Path) -> io::Result<Mount> {
    let real = fs::canonicalize(path)?;
    find_mount(&fs::read_to_string("/proc/self/mounts")?, &real).ok_or_else(|| fail("Mount point tidak ditemukan"))
}

/// "titik\x1ffilesystem\x1f1 bila RO".
pub fn info(path: &Path) -> io::Result<String> {
    let m = current(path)?;
    Ok(format!("{}\u{1f}{}\u{1f}{}", m.point, m.fstype, m.readonly as u8))
}

pub fn remount(path: &Path, rw: bool) -> io::Result<String> {
    need_root()?;
    let m = current(path)?;
    if !PARTITIONS.contains(&m.point.as_str()) {
        return Err(fail(format!("Remount hanya untuk partisi sistem, bukan {}", m.point)));
    }
    if rw && matches!(m.fstype.as_str(), "erofs" | "squashfs") {
        return Err(fail(format!(
            "{} memakai {}, filesystem yang memang hanya bisa dibaca. Root pun tidak bisa menjadikannya RW. {MODULE_HINT}",
            m.point, m.fstype)));
    }
    let mut flags = libc::MS_REMOUNT;
    if !rw { flags |= libc::MS_RDONLY; }
    // Pertahankan opsi keamanan yang sudah ada.
    for (name, bit) in [("nosuid", libc::MS_NOSUID), ("nodev", libc::MS_NODEV), ("noexec", libc::MS_NOEXEC),
        ("noatime", libc::MS_NOATIME), ("nodiratime", libc::MS_NODIRATIME), ("relatime", libc::MS_RELATIME)]
    {
        if m.options.iter().any(|o| o == name) { flags |= bit; }
    }
    let target = cstr(Path::new(&m.point))?;
    let code = unsafe {
        libc::mount(std::ptr::null(), target.as_ptr(), std::ptr::null(), flags, std::ptr::null())
    };
    if code != 0 {
        let e = io::Error::last_os_error();
        let mode = if rw { "RW" } else { "RO" };
        let hint = if rw { MODULE_HINT } else { "" };
        return Err(fail(match e.raw_os_error() {
            Some(libc::EROFS) | Some(libc::EACCES) => format!(
                "Kernel menolak remount {mode}: {} dikunci read-only (verified boot/AVB atau susunan partisi). {hint}", m.point),
            Some(libc::EPERM) => "Izin mount ditolak. Cek izin su dan kebijakan SELinux.".into(),
            Some(libc::EBUSY) => "Partisi masih dipakai proses lain. Tutup file lalu coba lagi, atau reboot.".into(),
            _ => format!("Kernel menolak remount {mode}: {e}. {hint}"),
        }));
    }
    if current(path)?.readonly == rw {
        return Err(fail(format!("Perintah diterima, tetapi status {} tidak berubah. {MODULE_HINT}", m.point)));
    }
    info(path)
}

fn copy_label(from: &Path, to: &Path) -> io::Result<()> {
    let name = b"security.selinux\0";
    let (from, to) = (cstr(from)?, cstr(to)?);
    let mut label = [0u8; 256];
    let n = unsafe {
        libc::syscall(libc::SYS_getxattr, from.as_ptr(), name.as_ptr(), label.as_mut_ptr(), label.len())
    };
    if n <= 0 { return Ok(()); } // tanpa SELinux (mis. saat tes di PC)
    let code = unsafe {
        libc::syscall(libc::SYS_setxattr, to.as_ptr(), name.as_ptr(), label.as_ptr(), n as usize, 0)
    };
    if code != 0 { return Err(io::Error::last_os_error()); }
    Ok(())
}

/// Tulis ke file sementara dengan pemilik, izin, dan label SELinux yang sama, lalu rename.
fn replace(dst: &Path, data: &[u8], like: &Path, meta: &Metadata) -> io::Result<()> {
    let tmp = dst.with_file_name(format!(".nsfile-write-{}", std::process::id()));
    let result = (|| -> io::Result<()> {
        let _ = fs::remove_file(&tmp);
        let mut f = OpenOptions::new().write(true).create_new(true).mode(0o600).open(&tmp)?;
        f.write_all(data)?;
        fchown(&f, Some(meta.uid()), Some(meta.gid()))?;
        f.set_permissions(meta.permissions())?;
        copy_label(like, &tmp)?;
        f.sync_all()?;
        fs::rename(&tmp, dst)?;
        File::open(dst.parent().unwrap_or(Path::new("/")))?.sync_all()
    })();
    if result.is_err() { let _ = fs::remove_file(&tmp); }
    result.map_err(|e| {
        let message: String = match e.raw_os_error() {
            Some(libc::ENOSPC) => "Partisi penuh, file asli tidak diubah.".to_string(),
            Some(libc::EROFS) => format!("Partisi read-only, file tidak diubah. {MODULE_HINT}"),
            _ => format!("Gagal menulis {}: {e}", dst.display()),
        };
        fail(message)
    })
}

/// Simpan file sistem. Versi sebelum edit pertama disimpan sebagai `<nama>.nsfile.bak`.
pub fn write_system(path: &Path, text: &str) -> io::Result<String> {
    need_root()?;
    let real = fs::canonicalize(path)?;
    let meta = fs::metadata(&real)?;
    if !meta.is_file() { return Err(fail("Bukan file")); }
    let m = current(&real)?;
    if m.readonly {
        return Err(fail(format!("{} masih RO, file tidak diubah. Buka menu titik tiga → Remount partisi.", m.point)));
    }
    let mut backup = real.clone().into_os_string();
    backup.push(BACKUP);
    let backup = PathBuf::from(backup);
    if fs::symlink_metadata(&backup).is_err() {
        replace(&backup, &fs::read(&real)?, &real, &meta)?;
    }
    replace(&real, text.as_bytes(), &real, &meta)?;
    Ok(backup.to_string_lossy().into_owned())
}

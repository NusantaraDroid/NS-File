//! Operasi file. Dipakai JNI (hak aplikasi) dan `nsd` (ADB / root), jadi semua fitur sama di ketiganya.
use sha2::Digest;
use std::cmp::Reverse;
use std::collections::{BinaryHeap, HashMap};
use std::fs::{self, File, Metadata};
use std::io::{self, Read, Write};
use std::os::unix::fs::{symlink, MetadataExt, PermissionsExt};
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::SeqCst};
use std::sync::Mutex;
use std::time::{Instant, SystemTime, UNIX_EPOCH};

const RS: &str = "\u{1e}";
const TRASH: &str = ".NsTrash";

static DONE: AtomicU64 = AtomicU64::new(0);
static TOTAL: AtomicU64 = AtomicU64::new(0);
static CANCEL: AtomicBool = AtomicBool::new(false);
static NAME: Mutex<String> = Mutex::new(String::new());
static SEQ: AtomicU64 = AtomicU64::new(0);
/// Hasil sementara analisis, dibaca UI selagi `analyze` masih berjalan.
static PARTIAL: Mutex<String> = Mutex::new(String::new());

pub fn progress() -> String {
    let n = NAME.lock().unwrap_or_else(|e| e.into_inner()).clone();
    format!("{}\u{1f}{}\u{1f}{}", DONE.load(SeqCst), TOTAL.load(SeqCst), n)
}
pub fn cancel() {
    CANCEL.store(true, SeqCst);
}
/// Dipanggil sebelum operasi panjang (satu operasi panjang pada satu waktu).
pub fn reset() {
    DONE.store(0, SeqCst);
    TOTAL.store(0, SeqCst);
    CANCEL.store(false, SeqCst);
    set_name(Path::new(""));
}
pub fn check() -> io::Result<()> {
    if CANCEL.load(SeqCst) { Err(io::Error::other("Dibatalkan")) } else { Ok(()) }
}
pub fn set_total(n: u64) {
    TOTAL.store(n, SeqCst);
}
pub fn step(n: u64) {
    DONE.fetch_add(n, SeqCst);
}
pub fn set_name(p: &Path) {
    let n = p.file_name().map_or(String::new(), |n| n.to_string_lossy().replace(['\n', '\r'], " "));
    *NAME.lock().unwrap_or_else(|e| e.into_inner()) = n;
}

fn millis(m: &Metadata) -> u128 {
    m.modified().ok().and_then(|t| t.duration_since(UNIX_EPOCH).ok()).map_or(0, |d| d.as_millis())
}
fn exists(p: &Path) -> bool {
    fs::symlink_metadata(p).is_ok()
}
fn lower_name(p: &Path) -> String {
    p.file_name().map_or(String::new(), |n| n.to_string_lossy().to_lowercase())
}
fn ext(p: &Path) -> String {
    p.extension().map_or(String::new(), |e| e.to_string_lossy().to_lowercase())
}

fn row(p: &Path) -> Option<String> {
    let lm = fs::symlink_metadata(p).ok()?;
    let link = lm.file_type().is_symlink();
    let m = if link { fs::metadata(p).unwrap_or(lm) } else { lm };
    Some(format!("{}\u{1f}{}\u{1f}{}\u{1f}{}\u{1f}{}\u{1f}{}",
        m.is_dir() as u8, m.len(), millis(&m), m.mode() & 0o7777, link as u8, p.to_string_lossy()))
}

/// Jalan seluruh pohon tanpa mengikuti symlink; folder tempat sampah dilewati.
fn walk(root: &Path, f: &mut dyn FnMut(&Path, &Metadata) -> bool) {
    let mut stack = vec![root.to_path_buf()];
    while let Some(d) = stack.pop() {
        let Ok(rd) = fs::read_dir(&d) else { continue };
        for e in rd.flatten() {
            let p = e.path();
            let Ok(m) = fs::symlink_metadata(&p) else { continue };
            if m.is_dir() {
                if e.file_name() == TRASH { continue; }
                stack.push(p.clone());
            }
            if !f(&p, &m) { return; }
        }
    }
}

fn tree_size(p: &Path) -> (u64, u64, u64) {
    let (mut bytes, mut files, mut dirs) = (0, 0, 0);
    match fs::symlink_metadata(p) {
        Ok(m) if m.is_dir() => {
            dirs += 1;
            walk(p, &mut |_, m| {
                if m.is_dir() { dirs += 1 } else { files += 1; bytes += m.len() }
                true
            });
        }
        Ok(m) => { files += 1; bytes += m.len(); }
        Err(_) => {}
    }
    (bytes, files, dirs)
}

fn search(dir: &Path, q: &str, exts: &str, min: u64) -> io::Result<String> {
    fs::read_dir(dir)?;
    let q = q.to_lowercase();
    let exts: Vec<&str> = exts.split(',').filter(|s| !s.is_empty()).collect();
    let mut out = Vec::new();
    walk(dir, &mut |p, m| {
        let files_only = !exts.is_empty() || min > 0;
        if (!files_only || !m.is_dir()) && m.len() >= min
            && lower_name(p).contains(&q)
            && (exts.is_empty() || exts.contains(&ext(p).as_str()))
        {
            out.extend(row(p));
        }
        out.len() < 20_000
    });
    Ok(out.join(RS))
}

fn recent(dir: &Path) -> io::Result<String> {
    fs::read_dir(dir)?;
    let mut heap: BinaryHeap<Reverse<(u128, PathBuf)>> = BinaryHeap::new();
    walk(dir, &mut |p, m| {
        if m.is_file() && !p.strip_prefix(dir).unwrap_or(p).components()
            .any(|c| c.as_os_str().to_string_lossy().starts_with('.'))
        {
            heap.push(Reverse((millis(m), p.to_path_buf())));
            if heap.len() > 200 { heap.pop(); }
        }
        true
    });
    Ok(heap.into_sorted_vec().iter().filter_map(|Reverse((_, p))| row(p)).collect::<Vec<_>>().join(RS))
}

/// Nama baru "foto (1).jpg" bila sudah ada.
pub fn unique(p: PathBuf) -> PathBuf {
    if !exists(&p) { return p; }
    let name = p.file_name().map_or(String::new(), |n| n.to_string_lossy().into_owned());
    let lower = name.to_ascii_lowercase();
    let cut = if p.is_dir() { None } else {
        [".tar.gz", ".tar.bz2", ".tar.xz"].iter().find(|s| lower.ends_with(*s)).map(|s| name.len() - s.len())
            .or_else(|| name.rfind('.').filter(|&i| i > 0))
    };
    let (stem, suffix) = cut.map_or((name.as_str(), ""), |i| name.split_at(i));
    (1..).map(|n| p.with_file_name(format!("{stem} ({n}){suffix}"))).find(|c| !exists(c)).unwrap_or(p)
}

fn same_file(a: &Path, b: &Path) -> bool {
    match (fs::symlink_metadata(a), fs::symlink_metadata(b)) {
        (Ok(x), Ok(y)) => x.dev() == y.dev() && x.ino() == y.ino(),
        _ => false,
    }
}

/// Tolak menghapus / memindah akar penyimpanan dan folder sistem.
fn guard(p: &Path) -> io::Result<()> {
    const NO: &[&str] = &["", "/storage", "/storage/emulated", "/storage/emulated/0", "/storage/self",
        "/storage/self/primary", "/sdcard", "/data", "/data/data", "/system", "/vendor",
        "/storage/emulated/0/Android", "/storage/emulated/0/Android/data", "/storage/emulated/0/Android/obb"];
    let s = p.to_string_lossy();
    if !p.is_absolute() || p.components().any(|c| c == Component::ParentDir)
        || NO.contains(&s.trim_end_matches('/')) || p.parent() == Some(Path::new("/storage"))
    {
        return Err(io::Error::other(format!("Folder ini dilindungi: {s}")));
    }
    Ok(())
}

/// Salin ke file sementara lalu rename, jadi file tujuan tidak pernah setengah jadi.
fn copy_file(src: &Path, dst: &Path, m: &Metadata, durable: bool) -> io::Result<()> {
    let tmp = dst.with_file_name(format!(".nsfile-part-{}-{}", std::process::id(), SEQ.fetch_add(1, SeqCst)));
    let result = (|| {
        let mut i = File::open(src)?;
        let mut o = File::create(&tmp)?;
        let mut buf = vec![0u8; 1 << 18];
        loop {
            check()?;
            let n = i.read(&mut buf)?;
            if n == 0 { break; }
            o.write_all(&buf[..n])?;
            step(n as u64);
        }
        if let Ok(t) = m.modified() { let _ = o.set_modified(t); }
        // Saat memindah, data harus sudah di media sebelum sumber dihapus.
        if durable { o.sync_all()?; }
        fs::rename(&tmp, dst)?;
        if durable {
            // Sinkron folder: sebagian filesystem (FUSE) menolak, jadi diabaikan.
            if let Some(d) = dst.parent() { let _ = File::open(d).and_then(|d| d.sync_all()); }
        }
        Ok(())
    })();
    if result.is_err() { let _ = fs::remove_file(&tmp); }
    result
}

#[derive(Clone, Copy, PartialEq)]
enum Policy { Fail, Overwrite, Skip, Keep }
impl Policy {
    fn parse(s: &str) -> Policy {
        match s { "1" => Policy::Overwrite, "2" => Policy::Skip, "3" => Policy::Keep, _ => Policy::Fail }
    }
}

fn merge(src: &Path, dst: &Path, policy: Policy, cut: bool) -> io::Result<()> {
    check()?;
    set_name(src);
    let sm = fs::symlink_metadata(src)?;
    let dm = fs::symlink_metadata(dst).ok();
    if let Some(d) = &dm {
        if policy == Policy::Skip && !(sm.is_dir() && d.is_dir()) { return Ok(()); }
        if sm.is_dir() != d.is_dir() {
            return Err(io::Error::other(format!("Tidak bisa menimpa folder dengan file atau sebaliknya: {}", dst.display())));
        }
    }
    // Satu filesystem: cukup rename (juga saat menimpa file). Folder yang sudah ada digabung.
    if cut && !(sm.is_dir() && dm.is_some()) && fs::rename(src, dst).is_ok() {
        return Ok(());
    }
    if sm.is_dir() {
        if dm.is_none() { fs::create_dir(dst)?; }
        for e in fs::read_dir(src)? {
            let e = e?;
            merge(&e.path(), &dst.join(e.file_name()), policy, cut)?;
        }
        if cut { let _ = fs::remove_dir(src); } // tetap ada kalau ada isi yang dilewati
        return Ok(());
    }
    if sm.file_type().is_symlink() {
        let target = fs::read_link(src)?;
        if dm.is_some() { fs::remove_file(dst)?; }
        symlink(target, dst)?;
    } else {
        copy_file(src, dst, &sm, cut)?;
    }
    if cut { fs::remove_file(src)?; }
    Ok(())
}

fn transfer(dir: &Path, policy: Policy, srcs: &[String], cut: bool) -> io::Result<()> {
    reset();
    // Pindah antar penyimpanan = salin, jadi butuh total. Di perangkat sama cukup rename.
    let dev = fs::metadata(dir)?.dev();
    set_total(srcs.iter().filter(|s| !cut || fs::symlink_metadata(s).is_ok_and(|m| m.dev() != dev))
        .map(|s| tree_size(Path::new(s)).0).sum());
    let real_dir = fs::canonicalize(dir)?;
    for s in srcs {
        let src = Path::new(s);
        if cut { guard(src)?; }
        let name = src.file_name().ok_or_else(|| io::Error::other("Nama tidak valid"))?;
        if fs::symlink_metadata(src)?.is_dir() && real_dir.starts_with(fs::canonicalize(src)?) {
            return Err(io::Error::other("Tidak bisa menyalin/pindah ke dalam folder itu sendiri"));
        }
        let mut dst = dir.join(name);
        if exists(&dst) {
            if same_file(src, &dst) {
                if cut { continue; }
                dst = unique(dst); // tempel di folder yang sama = duplikat
            } else if policy == Policy::Keep {
                dst = unique(dst);
            } else if policy == Policy::Fail {
                return Err(io::Error::other(format!("Sudah ada: {}", name.to_string_lossy())));
            }
        }
        merge(src, &dst, policy, cut)?;
    }
    Ok(())
}

fn wipe(p: &Path) -> io::Result<()> {
    check()?;
    let m = fs::symlink_metadata(p)?;
    set_name(p);
    if m.is_dir() {
        for e in fs::read_dir(p)? { wipe(&e?.path())?; }
        fs::remove_dir(p)
    } else {
        step(1);
        fs::remove_file(p)
    }
}

fn now_ms() -> u128 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis())
}

fn to_trash(root: &Path, paths: &[String]) -> io::Result<()> {
    reset();
    let t = root.join(TRASH);
    fs::create_dir_all(&t)?;
    let _ = File::create(t.join(".nomedia"));
    for s in paths {
        let p = Path::new(s);
        guard(p)?;
        if p.starts_with(&t) || t.starts_with(p) { return Err(io::Error::other("Sudah di tempat sampah")); }
        let name = p.file_name().ok_or_else(|| io::Error::other("Nama tidak valid"))?;
        fs::symlink_metadata(p)?;
        let slot = t.join(format!("{}-{}", now_ms(), SEQ.fetch_add(1, SeqCst)));
        fs::create_dir(&slot)?;
        fs::write(slot.join(".origin"), s)?;
        merge(p, &slot.join(name), Policy::Overwrite, true)?;
    }
    Ok(())
}

fn slot_of(root: &Path, id: &str) -> io::Result<(PathBuf, PathBuf, PathBuf)> {
    if id.is_empty() || !id.chars().all(|c| c.is_ascii_digit() || c == '-') {
        return Err(io::Error::other("ID tidak valid"));
    }
    let slot = root.join(TRASH).join(id);
    let origin = PathBuf::from(fs::read_to_string(slot.join(".origin"))?);
    let item = slot.join(origin.file_name().ok_or_else(|| io::Error::other("Data sampah rusak"))?);
    Ok((slot, item, origin))
}

fn trash_list(root: &Path) -> io::Result<String> {
    let Ok(rd) = fs::read_dir(root.join(TRASH)) else { return Ok(String::new()) };
    let mut out = Vec::new();
    for e in rd.flatten() {
        let id = e.file_name().to_string_lossy().into_owned();
        let Ok((_, item, origin)) = slot_of(root, &id) else { continue };
        let time = id.split('-').next().unwrap_or("0").to_string();
        out.push(format!("{id}\u{1f}{}\u{1f}{time}\u{1f}{}\u{1f}{}",
            origin.to_string_lossy(), tree_size(&item).0, item.is_dir() as u8));
    }
    Ok(out.join(RS))
}

fn restore(root: &Path, ids: &[String]) -> io::Result<()> {
    reset();
    for id in ids {
        let (slot, item, origin) = slot_of(root, id)?;
        if let Some(parent) = origin.parent() { fs::create_dir_all(parent)?; }
        merge(&item, &unique(origin), Policy::Keep, true)?;
        wipe(&slot)?;
    }
    Ok(())
}

fn empty_trash(root: &Path, ids: &[String]) -> io::Result<()> {
    reset();
    let t = root.join(TRASH);
    if ids.is_empty() {
        if exists(&t) { wipe(&t)?; }
    } else {
        for id in ids { wipe(&slot_of(root, id)?.0)?; }
    }
    Ok(())
}

fn category(e: &str) -> &'static str {
    match e {
        "jpg" | "jpeg" | "png" | "gif" | "webp" | "heic" | "bmp" | "svg" | "dng" => "Gambar",
        "mp4" | "mkv" | "webm" | "avi" | "mov" | "3gp" | "flv" | "ts" => "Video",
        "mp3" | "m4a" | "aac" | "flac" | "wav" | "ogg" | "opus" | "amr" => "Audio",
        "pdf" | "doc" | "docx" | "xls" | "xlsx" | "ppt" | "pptx" | "txt" | "md" | "csv" | "epub" => "Dokumen",
        "apk" | "apks" | "xapk" | "apkm" => "APK",
        "zip" | "rar" | "7z" | "tar" | "gz" | "bz2" | "xz" | "tgz" => "Arsip",
        _ => "Lainnya",
    }
}

fn hash_with<D: Digest>(p: &Path, limit: u64) -> io::Result<Vec<u8>> {
    let mut f = File::open(p)?.take(limit);
    let mut h = D::new();
    let mut buf = vec![0u8; 1 << 18];
    loop {
        check()?;
        let n = f.read(&mut buf)?;
        if n == 0 { break; }
        h.update(&buf[..n]);
        step(n as u64);
    }
    Ok(h.finalize().to_vec())
}
fn hex(v: &[u8]) -> String {
    v.iter().map(|b| format!("{b:02x}")).collect()
}
fn hashes(p: &Path) -> io::Result<String> {
    reset();
    let m = fs::metadata(p)?;
    if !m.is_file() { return Err(io::Error::other("Checksum hanya untuk file")); }
    set_total(m.len() * 3);
    Ok(format!("{}\u{1f}{}\u{1f}{}",
        hex(&hash_with::<md5::Md5>(p, u64::MAX)?),
        hex(&hash_with::<sha1::Sha1>(p, u64::MAX)?),
        hex(&hash_with::<sha2::Sha256>(p, u64::MAX)?)))
}

type Cats = HashMap<&'static str, (u64, u64)>;
type Large = BinaryHeap<Reverse<(u64, PathBuf)>>;

fn summary(cats: &Cats, large: &Large) -> Vec<String> {
    let mut out: Vec<String> = cats.iter().map(|(k, (b, n))| format!("C\u{1f}{k}\u{1f}{b}\u{1f}{n}")).collect();
    out.extend(large.clone().into_sorted_vec().iter().map(|Reverse((s, p))| format!("L\u{1f}{s}\u{1f}{}", p.to_string_lossy())));
    out
}

/// stage 0 = masih memindai, 1 = mencari duplikat.
fn publish(stage: u8, rows: &[String]) {
    let mut s = format!("S\u{1f}{stage}");
    for r in rows {
        s.push_str(RS);
        s.push_str(r);
    }
    *PARTIAL.lock().unwrap_or_else(|e| e.into_inner()) = s;
}

fn analyze(root: &Path) -> io::Result<String> {
    reset();
    fs::read_dir(root)?;
    publish(0, &[]);
    let mut last = Instant::now();
    let mut cats = Cats::new();
    let mut large = Large::new();
    let mut sizes: HashMap<u64, Vec<PathBuf>> = HashMap::new();
    walk(root, &mut |p, m| {
        if m.is_file() {
            let c = cats.entry(category(&ext(p))).or_default();
            c.0 += m.len();
            c.1 += 1;
            step(m.len());
            set_name(p);
            large.push(Reverse((m.len(), p.to_path_buf())));
            if large.len() > 40 { large.pop(); }
            if m.len() >= 102_400 { sizes.entry(m.len()).or_default().push(p.to_path_buf()); }
            if last.elapsed().as_millis() >= 300 {
                publish(0, &summary(&cats, &large));
                last = Instant::now();
            }
        }
        check().is_ok()
    });
    check()?;
    let mut out = summary(&cats, &large);
    publish(1, &out);

    // Duplikat: ukuran sama -> 64 KB awal sama -> SHA-256 penuh sama.
    let mut same: Vec<(u64, Vec<PathBuf>)> = sizes.into_iter().filter(|(_, v)| v.len() > 1).collect();
    same.sort_by(|a, b| b.0.cmp(&a.0));
    DONE.store(0, SeqCst);
    let (mut group, mut budget) = (0, 4u64 << 30);
    for (size, files) in same {
        if group >= 40 || budget < size { continue; }
        let mut heads: HashMap<Vec<u8>, Vec<PathBuf>> = HashMap::new();
        for f in files {
            set_name(&f);
            if let Ok(h) = hash_with::<sha2::Sha256>(&f, 65_536) { heads.entry(h).or_default().push(f); }
        }
        for c in heads.into_values().filter(|v| v.len() > 1) {
            let mut full: HashMap<Vec<u8>, Vec<PathBuf>> = HashMap::new();
            for f in c {
                budget = budget.saturating_sub(size);
                if let Ok(h) = hash_with::<sha2::Sha256>(&f, u64::MAX) { full.entry(h).or_default().push(f); }
            }
            for d in full.into_values().filter(|v| v.len() > 1) {
                out.extend(d.iter().map(|p| format!("D\u{1f}{group}\u{1f}{size}\u{1f}{}", p.to_string_lossy())));
                group += 1;
            }
            publish(1, &out);
        }
        check()?;
    }
    Ok(out.join(RS))
}

fn stat(paths: &[String]) -> io::Result<String> {
    let first = fs::symlink_metadata(paths.first().ok_or_else(|| io::Error::other("Kosong"))?)?;
    let (mut b, mut f, mut d) = (0, 0, 0);
    for p in paths {
        let t = tree_size(Path::new(p));
        b += t.0;
        f += t.1;
        d += t.2;
    }
    Ok(format!("{f}\u{1f}{d}\u{1f}{b}\u{1f}{:o}\u{1f}{}\u{1f}{}\u{1f}{}",
        first.mode() & 0o7777, first.uid(), first.gid(), millis(&first)))
}

fn dispatch(cmd: &str, a: &[String]) -> io::Result<String> {
    let bad = || io::Error::other(format!("Argumen perintah '{cmd}' tidak lengkap"));
    let s = |i: usize| a.get(i).map(String::as_str).ok_or_else(bad);
    let p = |i: usize| s(i).map(Path::new);
    let rest = |i: usize| a.get(i..).unwrap_or(&[]);
    let done = |r: io::Result<()>| r.map(|_| String::new());
    match cmd {
        "ping" => Ok("pong".into()),
        "analyze_partial" => Ok(PARTIAL.lock().unwrap_or_else(|e| e.into_inner()).clone()),
        "list" => Ok(fs::read_dir(p(0)?)?.flatten().filter_map(|e| row(&e.path())).collect::<Vec<_>>().join(RS)),
        "search" => search(p(0)?, s(1)?, s(2)?, s(3)?.parse().unwrap_or(0)),
        "recent" => recent(p(0)?),
        "stat" => stat(a),
        "hash" => hashes(p(0)?),
        "analyze" => analyze(p(0)?),
        "mkdir" => done(fs::create_dir(p(0)?)),
        "touch" => done(fs::OpenOptions::new().write(true).create_new(true).open(p(0)?).map(drop)),
        "chmod" => done(fs::set_permissions(p(1)?, fs::Permissions::from_mode(
            u32::from_str_radix(s(0)?, 8).map_err(io::Error::other)? & 0o7777))),
        "rename" => {
            let (from, to) = (p(0)?, p(1)?);
            guard(from)?;
            if exists(to) && !same_file(from, to) { return Err(io::Error::other("Nama sudah dipakai")); }
            done(fs::rename(from, to))
        }
        "conflicts" => {
            let dir = p(0)?;
            Ok(rest(1).iter().filter_map(|x| {
                let src = Path::new(x);
                let dst = dir.join(src.file_name()?);
                (exists(&dst) && !same_file(src, &dst)).then(|| dst.file_name().unwrap_or_default().to_string_lossy().into_owned())
            }).collect::<Vec<_>>().join(RS))
        }
        "copy" => done(transfer(p(0)?, Policy::parse(s(1)?), rest(2), false)),
        "move" => done(transfer(p(0)?, Policy::parse(s(1)?), rest(2), true)),
        "delete" => {
            reset();
            done(a.iter().try_for_each(|x| { guard(Path::new(x))?; wipe(Path::new(x)) }))
        }
        "trash" => done(to_trash(p(0)?, rest(1))),
        "trash_list" => trash_list(p(0)?),
        "restore" => done(restore(p(0)?, rest(1))),
        "empty_trash" => done(empty_trash(p(0)?, rest(1))),
        "zip" => done(crate::arch::zip(p(0)?, s(1)?, rest(2))),
        "extract" => crate::arch::extract(p(0)?, p(1)?, s(2)?),
        "arlist" => crate::arch::list(p(0)?, s(1)?),
        "arread" => crate::arch::read_entry(p(0)?, s(1)?, s(2)?, p(3)?),
        "mountinfo" => crate::system::info(p(0)?),
        "remount" => crate::system::remount(p(0)?, s(1)? == "rw"),
        "write_system" => crate::system::write_system(p(0)?, s(1)?),
        _ => Err(io::Error::other(format!("Perintah tidak dikenal: {cmd}"))),
    }
}

/// Hasil: "+isi" bila sukses, "!pesan" bila gagal.
pub fn run(cmd: &str, args: &[String]) -> String {
    match dispatch(cmd, args) {
        Ok(s) => format!("+{s}"),
        Err(e) => match e.kind() {
            io::ErrorKind::PermissionDenied => "!Akses ditolak".into(),
            io::ErrorKind::NotFound => "!File atau folder tidak ditemukan".into(),
            io::ErrorKind::StorageFull => "!Penyimpanan penuh".into(),
            _ => format!("!{e}"),
        },
    }
}

//! ZIP (termasuk AES), TAR, TAR.GZ/BZ2/XZ, 7z, GZ/BZ2/XZ tunggal.
use crate::ops::{check, reset, set_name, set_total, step, unique};
use std::fs::{self, File};
use std::io::{self, BufReader, Read, Write};
use std::path::{Component, Path, PathBuf};
use zip::write::SimpleFileOptions;
use zip::{AesMode, CompressionMethod, ZipArchive, ZipWriter};

fn pump(r: &mut dyn Read, w: &mut dyn Write) -> io::Result<()> {
    let mut buf = vec![0u8; 1 << 17];
    loop {
        check()?;
        let n = r.read(&mut buf)?;
        if n == 0 { return Ok(()); }
        w.write_all(&buf[..n])?;
        step(n as u64);
    }
}

/// Cegah "zip slip": hanya komponen path biasa yang diterima.
fn safe(name: &str) -> Option<PathBuf> {
    let p = Path::new(name);
    let ok = p.components().all(|c| matches!(c, Component::Normal(_) | Component::CurDir));
    (ok && !name.is_empty()).then(|| p.to_path_buf())
}

fn kind(p: &Path) -> (&'static str, String) {
    let n = p.file_name().map_or(String::new(), |n| n.to_string_lossy().into_owned());
    let l = n.to_ascii_lowercase();
    for (k, ends) in [("targz", &[".tar.gz", ".tgz"][..]), ("tarbz", &[".tar.bz2", ".tbz2"]),
        ("tarxz", &[".tar.xz", ".txz"]), ("tar", &[".tar"]), ("7z", &[".7z"]), ("gz", &[".gz"]),
        ("bz", &[".bz2"]), ("xz", &[".xz"]), ("zip", &[".zip", ".jar", ".apk", ".apks", ".xapk", ".apkm", ".aar", ".cbz"])]
    {
        if let Some(e) = ends.iter().find(|e| l.ends_with(*e)) {
            return (k, n[..n.len() - e.len()].to_string());
        }
    }
    ("", n)
}

fn zerr(e: zip::result::ZipError) -> io::Error {
    use zip::result::ZipError as Z;
    match e {
        Z::InvalidPassword => io::Error::other("PASSWORD"),
        Z::UnsupportedArchive(m) if m.to_lowercase().contains("password") => io::Error::other("PASSWORD"),
        Z::Io(e) => e,
        e => io::Error::other(e.to_string()),
    }
}

fn add(w: &mut ZipWriter<File>, path: &Path, name: String, password: &str, skip: &Path) -> io::Result<()> {
    check()?;
    let m = fs::symlink_metadata(path)?;
    if m.file_type().is_symlink() || path == skip { return Ok(()); }
    set_name(path);
    let base = SimpleFileOptions::default()
        .compression_method(CompressionMethod::Deflated)
        .large_file(m.len() >= u32::MAX as u64 - 1024);
    if m.is_dir() {
        w.add_directory(name.as_str(), base).map_err(zerr)?;
        for e in fs::read_dir(path)? {
            let e = e?;
            add(w, &e.path(), format!("{name}/{}", e.file_name().to_string_lossy()), password, skip)?;
        }
    } else {
        if password.is_empty() {
            w.start_file(name, base).map_err(zerr)?;
        } else {
            w.start_file(name, base.with_aes_encryption(AesMode::Aes256, password)).map_err(zerr)?;
        }
        pump(&mut File::open(path)?, w)?;
    }
    Ok(())
}

pub fn zip(out: &Path, password: &str, srcs: &[String]) -> io::Result<()> {
    reset();
    if out.exists() { return Err(io::Error::other("File ZIP sudah ada")); }
    let tmp = out.with_extension("zip.part");
    let result = (|| {
        let mut w = ZipWriter::new(File::create(&tmp)?);
        for s in srcs {
            let p = Path::new(s);
            let name = p.file_name().ok_or_else(|| io::Error::other("Nama tidak valid"))?.to_string_lossy();
            add(&mut w, p, name.into_owned(), password, &tmp)?;
        }
        w.finish().map_err(zerr)?;
        fs::rename(&tmp, out)
    })();
    if result.is_err() { let _ = fs::remove_file(&tmp); }
    result
}

fn entry_file(root: &Path, rel: &Path) -> io::Result<File> {
    let p = root.join(rel);
    if let Some(d) = p.parent() { fs::create_dir_all(d)?; }
    set_name(&p);
    File::create(p)
}

fn untar(r: impl Read, root: &Path) -> io::Result<()> {
    for e in tar::Archive::new(r).entries()? {
        check()?;
        let mut e = e?;
        let Some(rel) = safe(&e.path()?.to_string_lossy()) else { continue };
        let t = e.header().entry_type();
        if t.is_dir() {
            fs::create_dir_all(root.join(rel))?;
        } else if t.is_file() {
            pump(&mut e, &mut entry_file(root, &rel)?)?;
        } // symlink / hardlink sengaja dilewati
    }
    Ok(())
}

fn unxz(src: &Path, out: &Path) -> io::Result<()> {
    lzma_rs::xz_decompress(&mut BufReader::new(File::open(src)?), &mut File::create(out)?)
        .map_err(|e| io::Error::other(format!("XZ rusak: {e:?}")))
}

fn seven(src: &Path, password: &str) -> io::Result<sevenz_rust2::ArchiveReader<File>> {
    let pw = if password.is_empty() { sevenz_rust2::Password::empty() } else { sevenz_rust2::Password::from(password) };
    sevenz_rust2::ArchiveReader::open(src, pw).map_err(serr)
}
fn serr(e: sevenz_rust2::Error) -> io::Error {
    let s = format!("{e:?}");
    if s.contains("Password") { io::Error::other("PASSWORD") } else { io::Error::other(s) }
}

fn unpack(src: &Path, root: &Path, stem: &str, password: &str) -> io::Result<()> {
    let open = || File::open(src).map(BufReader::new);
    match kind(src).0 {
        "zip" => {
            let mut z = ZipArchive::new(open()?).map_err(zerr)?;
            let mut total = 0;
            for i in 0..z.len() { total += z.by_index_raw(i).map_err(zerr)?.size(); }
            set_total(total);
            for i in 0..z.len() {
                check()?;
                let mut f = if password.is_empty() { z.by_index(i) } else { z.by_index_decrypt(i, password.as_bytes()) }
                    .map_err(zerr)?;
                let Some(rel) = f.enclosed_name() else { continue };
                if f.is_dir() {
                    fs::create_dir_all(root.join(rel))?;
                } else {
                    pump(&mut f, &mut entry_file(root, &rel)?)?;
                }
            }
            Ok(())
        }
        "tar" => untar(open()?, root),
        "targz" => untar(flate2::read::MultiGzDecoder::new(open()?), root),
        "tarbz" => untar(bzip2::read::MultiBzDecoder::new(open()?), root),
        "tarxz" => {
            let tmp = root.join(".nsfile-part.tar");
            unxz(src, &tmp)?;
            let r = untar(BufReader::new(File::open(&tmp)?), root);
            let _ = fs::remove_file(tmp);
            r
        }
        "gz" => pump(&mut flate2::read::MultiGzDecoder::new(open()?), &mut entry_file(root, Path::new(stem))?),
        "bz" => pump(&mut bzip2::read::MultiBzDecoder::new(open()?), &mut entry_file(root, Path::new(stem))?),
        "xz" => unxz(src, &root.join(stem)),
        "7z" => seven(src, password)?
            .for_each_entries(|e, r| {
                if let Some(rel) = safe(e.name()) {
                    if e.is_directory() {
                        fs::create_dir_all(root.join(rel))?;
                    } else {
                        pump(r, &mut entry_file(root, &rel)?)?;
                    }
                }
                Ok(true)
            })
            .map_err(serr),
        _ => Err(io::Error::other("Format arsip tidak didukung (RAR belum didukung)")),
    }
}

/// Selalu diekstrak ke folder baru, jadi tidak pernah menimpa file lama.
pub fn extract(src: &Path, dest: &Path, password: &str) -> io::Result<String> {
    reset();
    let (_, stem) = kind(src);
    let stem = if stem.is_empty() || stem == "." || stem == ".." { "arsip".into() } else { stem };
    let root = unique(dest.join(&stem));
    fs::create_dir(&root)?;
    let result = unpack(src, &root, &stem, password);
    if result.is_err() { let _ = fs::remove_dir_all(&root); }
    result.map(|_| root.to_string_lossy().into_owned())
}

pub fn list(src: &Path, password: &str) -> io::Result<String> {
    let mut out = Vec::new();
    let mut push = |dir: bool, size: u64, name: &str| {
        if out.len() < 5000 { out.push(format!("{}\u{1f}{size}\u{1f}{}", dir as u8, name.replace(['\u{1e}', '\u{1f}'], " "))); }
    };
    let open = || File::open(src).map(BufReader::new);
    let tar_list = |r: &mut dyn Read, push: &mut dyn FnMut(bool, u64, &str)| -> io::Result<()> {
        for e in tar::Archive::new(r).entries()? {
            let e = e?;
            push(e.header().entry_type().is_dir(), e.size(), &e.path()?.to_string_lossy());
        }
        Ok(())
    };
    match kind(src).0 {
        "zip" => {
            let mut z = ZipArchive::new(open()?).map_err(zerr)?;
            for i in 0..z.len() {
                let f = z.by_index_raw(i).map_err(zerr)?;
                push(f.is_dir(), f.size(), f.name());
            }
        }
        "tar" => tar_list(&mut open()?, &mut push)?,
        "targz" => tar_list(&mut flate2::read::MultiGzDecoder::new(open()?), &mut push)?,
        "tarbz" => tar_list(&mut bzip2::read::MultiBzDecoder::new(open()?), &mut push)?,
        "7z" => {
            for e in &seven(src, password)?.archive().files { push(e.is_directory(), e.size(), e.name()); }
        }
        _ => return Err(io::Error::other("Isi arsip ini tidak bisa dilihat, langsung ekstrak saja")),
    }
    Ok(out.join("\u{1e}"))
}

fn put(r: &mut dyn Read, size: u64, out: &Path) -> io::Result<()> {
    if size > 300 << 20 { return Err(io::Error::other("Terlalu besar untuk pratinjau, ekstrak saja")); }
    set_total(size);
    pump(r, &mut File::create(out)?)
}

fn tar_one(r: impl Read, name: &str, out: &Path) -> io::Result<bool> {
    for e in tar::Archive::new(r).entries()? {
        check()?;
        let mut e = e?;
        if e.header().entry_type().is_file() && e.path()?.to_string_lossy() == name {
            let size = e.size();
            put(&mut e, size, out)?;
            return Ok(true);
        }
    }
    Ok(false)
}

/// Baca satu entri ke folder pratinjau tanpa mengekstrak seluruh arsip.
pub fn read_entry(src: &Path, name: &str, password: &str, dir: &Path) -> io::Result<String> {
    reset();
    let file = Path::new(name).file_name().ok_or_else(|| io::Error::other("Nama tidak valid"))?;
    fs::create_dir_all(dir)?;
    let out = dir.join(file);
    let open = || File::open(src).map(BufReader::new);
    let found = match kind(src).0 {
        "zip" => {
            let mut z = ZipArchive::new(open()?).map_err(zerr)?;
            let mut f = if password.is_empty() { z.by_name(name) } else { z.by_name_decrypt(name, password.as_bytes()) }
                .map_err(zerr)?;
            let size = f.size();
            put(&mut f, size, &out)?;
            true
        }
        "tar" => tar_one(open()?, name, &out)?,
        "targz" => tar_one(flate2::read::MultiGzDecoder::new(open()?), name, &out)?,
        "tarbz" => tar_one(bzip2::read::MultiBzDecoder::new(open()?), name, &out)?,
        "7z" => {
            let mut found = false;
            seven(src, password)?
                .for_each_entries(|e, r| {
                    if e.name() == name && !e.is_directory() {
                        put(r, e.size(), &out)?;
                        found = true;
                        return Ok(false);
                    }
                    io::copy(r, &mut io::sink())?; // arsip solid harus tetap dibaca berurutan
                    Ok(true)
                })
                .map_err(serr)?;
            found
        }
        _ => false,
    };
    if !found { return Err(io::Error::other("Entri tidak bisa dibaca")); }
    Ok(out.to_string_lossy().into_owned())
}

//! Server FTP kecil (mode pasif) untuk memindah file HP <-> PC lewat Wi-Fi yang sama.
use std::fs::{self, File};
use std::io::{self, BufRead, BufReader, Read, Seek, SeekFrom, Write};
use std::net::{IpAddr, Shutdown, TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering::SeqCst};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant, UNIX_EPOCH};

struct Running { stop: Arc<AtomicBool>, clients: Arc<Mutex<Vec<TcpStream>>> }
static SERVER: Mutex<Option<Running>> = Mutex::new(None);

#[derive(Clone)]
struct Config { root: PathBuf, user: String, pass: String, readonly: bool }

pub fn stop() {
    if let Some(r) = SERVER.lock().unwrap_or_else(|e| e.into_inner()).take() {
        r.stop.store(true, SeqCst);
        for c in r.clients.lock().unwrap_or_else(|e| e.into_inner()).drain(..) {
            let _ = c.shutdown(Shutdown::Both);
        }
        thread::sleep(Duration::from_millis(250)); // beri waktu port dilepas
    }
}

pub fn start(root: &str, port: u16, user: &str, pass: &str, readonly: bool) -> io::Result<u16> {
    stop();
    if pass.is_empty() { return Err(io::Error::other("Password tidak boleh kosong")); }
    let cfg = Config { root: fs::canonicalize(root)?, user: user.into(), pass: pass.into(), readonly };
    let listener = TcpListener::bind(("0.0.0.0", port))?;
    listener.set_nonblocking(true)?;
    let port = listener.local_addr()?.port();
    let stop_flag = Arc::new(AtomicBool::new(false));
    let clients = Arc::new(Mutex::new(Vec::new()));
    *SERVER.lock().unwrap_or_else(|e| e.into_inner()) =
        Some(Running { stop: stop_flag.clone(), clients: clients.clone() });
    thread::spawn(move || {
        while !stop_flag.load(SeqCst) {
            match listener.accept() {
                Ok((s, _)) => {
                    let _ = s.set_nonblocking(false);
                    if let Ok(c) = s.try_clone() { clients.lock().unwrap_or_else(|e| e.into_inner()).push(c); }
                    let cfg = cfg.clone();
                    thread::spawn(move || { let _ = session(s, cfg); });
                }
                Err(_) => thread::sleep(Duration::from_millis(100)),
            }
        }
    });
    Ok(port)
}

/// Path virtual -> path asli. ".." tidak bisa keluar dari akar, symlink keluar juga ditolak.
fn resolve(root: &Path, cwd: &[String], arg: &str) -> Option<(Vec<String>, PathBuf)> {
    let mut parts = if arg.starts_with('/') { Vec::new() } else { cwd.to_vec() };
    for c in arg.split('/') {
        match c {
            "" | "." => {}
            ".." => { parts.pop(); }
            c => parts.push(c.to_string()),
        }
    }
    let real = parts.iter().fold(root.to_path_buf(), |p, c| p.join(c));
    let mut probe = real.as_path();
    while fs::symlink_metadata(probe).is_err() { probe = probe.parent()?; }
    fs::canonicalize(probe).ok()?.starts_with(root).then_some((parts, real))
}

/// Unix detik -> (tahun, bulan, hari, jam, menit, detik) UTC.
fn civil(secs: u64) -> (i64, u32, u32, u64, u64, u64) {
    let z = (secs / 86400) as i64 + 719_468;
    let era = z / 146_097;
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = (doy - (153 * mp + 2) / 5 + 1) as u32;
    let m = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
    let y = yoe + era * 400 + (m <= 2) as i64;
    (y, m, d, secs / 3600 % 24, secs / 60 % 60, secs % 60)
}

fn listing(dir: &Path, machine: bool) -> io::Result<String> {
    const MON: [&str; 12] = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
    let mut out = String::new();
    for e in fs::read_dir(dir)?.flatten() {
        let Ok(m) = fs::metadata(e.path()) else { continue };
        let name = e.file_name().to_string_lossy().replace(['\r', '\n'], " ");
        let secs = m.modified().ok().and_then(|t| t.duration_since(UNIX_EPOCH).ok()).map_or(0, |d| d.as_secs());
        let (y, mo, d, h, mi, s) = civil(secs);
        if machine {
            let t = if m.is_dir() { "dir" } else { "file" };
            out += &format!("type={t};size={};modify={y:04}{mo:02}{d:02}{h:02}{mi:02}{s:02}; {name}\r\n", m.len());
        } else {
            let t = if m.is_dir() { "drwxr-xr-x" } else { "-rw-r--r--" };
            out += &format!("{t} 1 nsfile nsfile {:>12} {} {d:02}  {y} {name}\r\n", m.len(), MON[(mo - 1) as usize]);
        }
    }
    Ok(out)
}

/// Terima koneksi data hanya dari IP klien yang sama.
fn data_conn(l: Option<TcpListener>, peer: IpAddr) -> io::Result<TcpStream> {
    let l = l.ok_or_else(|| io::Error::other("Pakai PASV dulu"))?;
    l.set_nonblocking(true)?;
    let start = Instant::now();
    while start.elapsed() < Duration::from_secs(15) {
        match l.accept() {
            Ok((s, a)) if a.ip() == peer => {
                s.set_nonblocking(false)?;
                s.set_read_timeout(Some(Duration::from_secs(60)))?;
                s.set_write_timeout(Some(Duration::from_secs(60)))?;
                return Ok(s);
            }
            Ok(_) => {}
            Err(_) => thread::sleep(Duration::from_millis(20)),
        }
    }
    Err(io::Error::other("Koneksi data tidak datang"))
}

fn session(stream: TcpStream, cfg: Config) -> io::Result<()> {
    let peer = stream.peer_addr()?.ip();
    let local = stream.local_addr()?.ip();
    stream.set_read_timeout(Some(Duration::from_secs(600)))?;
    let mut out = stream.try_clone()?;
    let mut input = BufReader::new(stream);
    let mut say = move |s: &str| out.write_all(format!("{s}\r\n").as_bytes());
    say("220 NS-File FTP")?;
    let (mut user_ok, mut authed, mut fails) = (false, false, 0);
    let mut cwd: Vec<String> = Vec::new();
    let mut passive: Option<TcpListener> = None;
    let mut rest = 0u64;
    let mut rename_from: Option<PathBuf> = None;
    loop {
        let mut raw = Vec::new();
        if (&mut input).take(8192).read_until(b'\n', &mut raw)? == 0 { return Ok(()); }
        let line = String::from_utf8_lossy(&raw);
        let line = line.trim_end_matches(['\r', '\n']);
        let (cmd, arg) = line.split_once(' ').unwrap_or((line, ""));
        let cmd = cmd.to_ascii_uppercase();
        match cmd.as_str() {
            "USER" => { user_ok = arg == cfg.user; authed = false; say("331 Masukkan password")?; continue; }
            "PASS" => {
                if user_ok && arg == cfg.pass {
                    authed = true;
                    say("230 Masuk")?;
                } else {
                    thread::sleep(Duration::from_secs(1));
                    fails += 1;
                    say("530 Login gagal")?;
                    if fails >= 3 { return Ok(()); }
                }
                continue;
            }
            "QUIT" => { say("221 Sampai jumpa")?; return Ok(()); }
            _ if !authed => { say("530 Login dulu")?; continue; }
            _ => {}
        }
        let target = |a: &str| resolve(&cfg.root, &cwd, a);
        let writes = matches!(cmd.as_str(), "STOR" | "APPE" | "DELE" | "RMD" | "MKD" | "RNFR" | "RNTO");
        if writes && cfg.readonly { say("550 Mode hanya-baca")?; continue; }
        match cmd.as_str() {
            "SYST" => say("215 UNIX Type: L8")?,
            "FEAT" => say("211-Fitur\r\n UTF8\r\n SIZE\r\n MLSD\r\n REST STREAM\r\n EPSV\r\n211 End")?,
            "OPTS" | "NOOP" | "TYPE" | "MODE" | "STRU" => say("200 OK")?,
            "PWD" | "XPWD" => say(&format!("257 \"/{}\"", cwd.join("/").replace('"', "\"\"")))?,
            "CWD" | "CDUP" => match target(if cmd == "CDUP" { ".." } else { arg }) {
                Some((v, p)) if p.is_dir() => { cwd = v; say("250 OK")? }
                _ => say("550 Folder tidak ada")?,
            },
            "PASV" | "EPSV" => {
                let l = TcpListener::bind(("0.0.0.0", 0))?;
                let port = l.local_addr()?.port();
                match (cmd.as_str(), local) {
                    ("EPSV", _) => say(&format!("229 Extended passive (|||{port}|)"))?,
                    (_, IpAddr::V4(ip)) => {
                        let o = ip.octets();
                        say(&format!("227 Passive ({},{},{},{},{},{})", o[0], o[1], o[2], o[3], port >> 8, port & 255))?
                    }
                    _ => say("425 Pakai EPSV")?,
                }
                passive = Some(l);
            }
            "LIST" | "NLST" | "MLSD" => {
                let a = if arg.starts_with('-') { "" } else { arg };
                let text = target(a).ok_or_else(|| io::Error::other("x")).and_then(|(_, p)| {
                    if cmd == "NLST" {
                        Ok(fs::read_dir(p)?.flatten().map(|e| format!("{}\r\n", e.file_name().to_string_lossy())).collect())
                    } else {
                        listing(&p, cmd == "MLSD")
                    }
                });
                match text {
                    Ok(t) => {
                        say("150 Mengirim daftar")?;
                        match data_conn(passive.take(), peer).and_then(|mut d| d.write_all(t.as_bytes())) {
                            Ok(()) => say("226 Selesai")?,
                            Err(_) => say("425 Gagal")?,
                        }
                    }
                    Err(_) => say("550 Tidak bisa membaca folder")?,
                }
            }
            "REST" => { rest = arg.parse().unwrap_or(0); say("350 OK")?; }
            "RETR" => match target(arg).and_then(|(_, p)| File::open(p).ok()) {
                Some(mut f) => {
                    say("150 Mengirim file")?;
                    let r = data_conn(passive.take(), peer).and_then(|mut d| {
                        f.seek(SeekFrom::Start(rest))?;
                        io::copy(&mut f, &mut d)
                    });
                    rest = 0;
                    say(if r.is_ok() { "226 Selesai" } else { "426 Transfer gagal" })?;
                }
                None => say("550 File tidak ada")?,
            },
            "STOR" | "APPE" => {
                let file = target(arg).and_then(|(_, p)| {
                    let mut o = fs::OpenOptions::new();
                    o.write(true).create(true);
                    if cmd == "APPE" { o.append(true); } else if rest == 0 { o.truncate(true); }
                    o.open(p).ok()
                });
                match file {
                    Some(mut f) => {
                        say("150 Menerima file")?;
                        let r = data_conn(passive.take(), peer).and_then(|mut d| {
                            if cmd == "STOR" && rest > 0 { f.seek(SeekFrom::Start(rest))?; }
                            io::copy(&mut d, &mut f)
                        });
                        rest = 0;
                        say(if r.is_ok() { "226 Selesai" } else { "426 Transfer gagal" })?;
                    }
                    None => say("550 Tidak bisa menulis")?,
                }
            }
            "SIZE" | "MDTM" => match target(arg).and_then(|(_, p)| fs::metadata(p).ok()).filter(|m| m.is_file()) {
                Some(m) if cmd == "SIZE" => say(&format!("213 {}", m.len()))?,
                Some(m) => {
                    let secs = m.modified().ok().and_then(|t| t.duration_since(UNIX_EPOCH).ok()).map_or(0, |d| d.as_secs());
                    let (y, mo, d, h, mi, s) = civil(secs);
                    say(&format!("213 {y:04}{mo:02}{d:02}{h:02}{mi:02}{s:02}"))?
                }
                None => say("550 File tidak ada")?,
            },
            "DELE" | "RMD" | "MKD" => {
                let ok = target(arg).filter(|(v, _)| !v.is_empty()).map(|(_, p)| match cmd.as_str() {
                    "DELE" => fs::remove_file(p),
                    "RMD" => fs::remove_dir(p),
                    _ => fs::create_dir(p),
                });
                say(match ok { Some(Ok(())) if cmd == "MKD" => "257 Dibuat", Some(Ok(())) => "250 OK", _ => "550 Gagal" })?;
            }
            "RNFR" => {
                rename_from = target(arg).filter(|(v, p)| !v.is_empty() && p.exists()).map(|x| x.1);
                say(if rename_from.is_some() { "350 Nama baru?" } else { "550 Tidak ada" })?;
            }
            "RNTO" => {
                let ok = match (rename_from.take(), target(arg)) {
                    (Some(a), Some((v, b))) if !v.is_empty() && !b.exists() => fs::rename(a, b).is_ok(),
                    _ => false,
                };
                say(if ok { "250 OK" } else { "550 Gagal" })?;
            }
            _ => say("502 Belum didukung")?,
        }
    }
}

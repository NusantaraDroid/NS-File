use nscore::{ftp, ops, pty, term::Term};
use std::fs;
use std::io::{Read, Write};
use std::path::PathBuf;
use std::process::{Command, Stdio};
use std::sync::Mutex;

// Status progres bersifat global, jadi tes dijalankan bergantian.
static LOCK: Mutex<()> = Mutex::new(());

fn tmp(name: &str) -> PathBuf {
    let d = std::env::temp_dir().join(format!("nsfile-test-{name}-{}", std::process::id()));
    let _ = fs::remove_dir_all(&d);
    fs::create_dir_all(&d).unwrap();
    d
}
fn run(c: &str, a: &[&str]) -> String {
    ops::run(c, &a.iter().map(|s| s.to_string()).collect::<Vec<_>>())
}
fn ok(c: &str, a: &[&str]) -> String {
    let r = run(c, a);
    assert!(r.starts_with('+'), "{c} {a:?} -> {r}");
    r[1..].to_string()
}
fn p(d: &PathBuf, s: &str) -> String {
    d.join(s).to_string_lossy().into_owned()
}
fn read(d: &PathBuf, s: &str) -> String {
    fs::read_to_string(d.join(s)).unwrap()
}

#[test]
fn salin_pindah_konflik() {
    let _l = LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let d = tmp("copy");
    fs::create_dir_all(d.join("a/sub")).unwrap();
    fs::create_dir(d.join("b")).unwrap();
    fs::write(d.join("a/x.txt"), "satu").unwrap();
    fs::write(d.join("a/sub/y.txt"), "dua").unwrap();
    ok("copy", &[&p(&d, "b"), "0", &p(&d, "a")]);
    assert_eq!(read(&d, "b/a/sub/y.txt"), "dua");
    assert!(run("copy", &[&p(&d, "b"), "0", &p(&d, "a")]).starts_with("!Sudah ada"));
    ok("copy", &[&p(&d, "b"), "3", &p(&d, "a")]);
    assert_eq!(read(&d, "b/a (1)/x.txt"), "satu");
    // Tempel di folder yang sama = duplikat; file asli tidak boleh rusak.
    ok("copy", &[&p(&d, "a"), "1", &p(&d, "a/x.txt")]);
    assert_eq!(read(&d, "a/x (1).txt"), "satu");
    assert_eq!(read(&d, "a/x.txt"), "satu");
    ok("move", &[&p(&d, "a"), "1", &p(&d, "a/x.txt")]);
    assert_eq!(read(&d, "a/x.txt"), "satu");
    assert!(run("copy", &[&p(&d, "a/sub"), "0", &p(&d, "a")]).contains("itu sendiri"));
    // Lewati: file yang sudah ada tetap, sumber tetap ada saat dipindah.
    fs::write(d.join("a/x.txt"), "baru").unwrap();
    ok("move", &[&p(&d, "b"), "2", &p(&d, "a")]);
    assert_eq!(read(&d, "b/a/x.txt"), "satu");
    assert_eq!(read(&d, "a/x.txt"), "baru");
    ok("move", &[&p(&d, "b"), "1", &p(&d, "a")]);
    assert_eq!(read(&d, "b/a/x.txt"), "baru");
    assert!(!d.join("a").exists());
}

#[test]
fn sampah_dan_pelindung() {
    let _l = LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let d = tmp("trash");
    let root = d.to_string_lossy().into_owned();
    fs::write(d.join("f.txt"), "isi").unwrap();
    ok("trash", &[&root, &p(&d, "f.txt")]);
    assert!(!d.join("f.txt").exists());
    let list = ok("trash_list", &[&root]);
    let id = list.split('\u{1f}').next().unwrap().to_string();
    ok("restore", &[&root, &id]);
    assert_eq!(read(&d, "f.txt"), "isi");
    assert_eq!(ok("trash_list", &[&root]), "");
    assert!(run("restore", &[&root, "../.."]).starts_with('!'));
    for bad in ["/", "/storage/emulated/0", "/storage/emulated/0/", "/storage/1234-ABCD", "relatif"] {
        assert!(run("delete", &[bad]).contains("dilindungi"), "{bad}");
    }
    assert!(run("trash", &[&root, &root]).starts_with('!'));
}

#[test]
fn arsip_zip_password_dan_slip() {
    let _l = LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let d = tmp("zip");
    fs::create_dir_all(d.join("data/kosong")).unwrap();
    fs::write(d.join("data/a.txt"), "halo".repeat(5000)).unwrap();
    for (name, pw) in [("biasa.zip", ""), ("kunci.zip", "rahasia")] {
        ok("zip", &[&p(&d, name), pw, &p(&d, "data")]);
        let out = ok("extract", &[&p(&d, name), &d.to_string_lossy(), pw]);
        assert_eq!(fs::read_to_string(format!("{out}/data/a.txt")).unwrap().len(), 20000);
        assert!(ok("arlist", &[&p(&d, name), pw]).contains("data/a.txt"));
    }
    assert_eq!(run("extract", &[&p(&d, "kunci.zip"), &d.to_string_lossy(), ""]), "!PASSWORD");
    assert!(run("extract", &[&p(&d, "kunci.zip"), &d.to_string_lossy(), "salah"]).starts_with('!'));
    // Nama entri berbahaya tidak boleh keluar dari folder tujuan.
    let mut w = zip::ZipWriter::new(fs::File::create(d.join("jahat.zip")).unwrap());
    w.start_file("../kabur.txt", zip::write::SimpleFileOptions::default()).unwrap();
    w.write_all(b"x").unwrap();
    w.finish().unwrap();
    fs::create_dir(d.join("o")).unwrap();
    ok("extract", &[&p(&d, "jahat.zip"), &p(&d, "o"), ""]);
    assert!(!d.join("o/kabur.txt").exists() && !d.join("kabur.txt").exists());
}

#[test]
fn arsip_tar_7z_gz() {
    let _l = LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let d = tmp("tar");
    fs::create_dir_all(d.join("src/in")).unwrap();
    fs::write(d.join("src/in/a.txt"), "isi arsip").unwrap();
    fs::write(d.join("src/in/kosong"), "").unwrap();
    let sh = |c: &str| assert!(Command::new("sh").arg("-c").arg(c).current_dir(d.join("src")).status().unwrap().success(), "{c}");
    sh("tar -cf ../a.tar in && tar -czf ../b.tar.gz in && tar -cjf ../c.tar.bz2 in && tar -cJf ../d.tar.xz in && gzip -c in/a.txt > ../e.txt.gz");
    let mut files = vec!["a.tar", "b.tar.gz", "c.tar.bz2", "d.tar.xz"];
    if Command::new("7z").arg("-h").stdout(Stdio::null()).status().is_ok() {
        sh("7z a -bso0 ../f.7z in");
        sh("7z a -bso0 -pabc -mhe=on ../g.7z in");
        files.push("f.7z");
    } else {
        eprintln!("7z tidak terpasang, dilewati");
    }
    for f in files {
        let out = ok("extract", &[&p(&d, f), &d.to_string_lossy(), ""]);
        assert_eq!(fs::read_to_string(format!("{out}/in/a.txt")).unwrap(), "isi arsip", "{f}");
    }
    if d.join("g.7z").exists() {
        assert!(run("extract", &[&p(&d, "g.7z"), &d.to_string_lossy(), ""]).starts_with('!'));
        ok("extract", &[&p(&d, "g.7z"), &d.to_string_lossy(), "abc"]);
    }
    let out = ok("extract", &[&p(&d, "e.txt.gz"), &d.to_string_lossy(), ""]);
    assert_eq!(fs::read_to_string(format!("{out}/e.txt")).unwrap(), "isi arsip");
}

#[test]
fn cari_analisis_hash() {
    let _l = LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let d = tmp("scan");
    let root = d.to_string_lossy().into_owned();
    fs::write(d.join("Foto.JPG"), vec![7u8; 200_000]).unwrap();
    fs::write(d.join("salinan.jpg"), vec![7u8; 200_000]).unwrap();
    fs::write(d.join("abc.txt"), "abc").unwrap();
    assert!(ok("search", &[&root, "foto", "", "0"]).contains("Foto.JPG"));
    assert_eq!(ok("search", &[&root, "", "jpg", "0"]).split('\u{1e}').count(), 2);
    let a = ok("analyze", &[&root]);
    assert!(a.contains("C\u{1f}Gambar\u{1f}400000\u{1f}2"), "{a}");
    assert_eq!(a.matches("D\u{1f}0\u{1f}").count(), 2);
    assert!(ok("hash", &[&p(&d, "abc.txt")]).starts_with("900150983cd24fb0d6963f7d28e17f72\u{1f}a9993e36"));
    assert!(ok("stat", &[&root]).starts_with("3\u{1f}1\u{1f}400003"));
    assert!(ok("recent", &[&root]).contains("abc.txt"));
}

#[test]
fn shell_pty_asli() {
    let s = |v: &[&str]| v.iter().map(|s| s.to_string()).collect::<Vec<_>>();
    let (fd, pid) = pty::spawn(&s(&["/bin/sh"]), &s(&["TERM=xterm-256color", "PS1=$ "]), "/tmp", 24, 80).unwrap();
    pty::write(fd, b"tty; stty size; pwd; exit 7\n");
    let mut all = Vec::new();
    let mut buf = [0u8; 4096];
    loop {
        let n = pty::read(fd, &mut buf);
        if n < 0 { break; }
        all.extend_from_slice(&buf[..n as usize]);
    }
    let text = String::from_utf8_lossy(&all);
    assert!(text.contains("/dev/pts/"), "{text}");
    assert!(text.contains("24 80") && text.contains("/tmp"), "{text}");
    assert_eq!(pty::finish(fd, pid), 7);
}

#[test]
fn layar_terminal() {
    let mut t = Term::new(5, 20);
    t.feed(b"\x1b[31;1mA\x1b[0mB\r\n");
    let s = t.snapshot();
    assert_eq!((s[0], s[1], s[2], s[3]), (5, 20, 1, 0));
    assert_eq!(s[8] & 0x1f_ffff, 'A' as i32);
    assert_eq!((s[8] >> 24 & 1, s[9]), (1, 1));
    for i in 0..50 { t.feed(format!("baris {i}\r\n").as_bytes()); }
    assert_eq!(t.scroll(30), 30); // lebih dari tinggi layar: tidak boleh panik
    assert_eq!(t.snapshot().len(), 8 + 5 * 20 * 3);
    t.resize(3, 10);
    assert_eq!(t.snapshot().len(), 8 + 3 * 10 * 3);
}

#[test]
fn helper_lewat_stdin() {
    let d = tmp("cli ' $(x)");
    fs::write(d.join("nama 'aneh' $(rm).txt"), "x").unwrap();
    let args = ["list", &d.to_string_lossy()];
    let mut child = Command::new(env!("CARGO_BIN_EXE_nsd")).arg("-").stdin(Stdio::piped()).stdout(Stdio::piped()).spawn().unwrap();
    let mut input = format!("{}\n", args.len());
    for a in args { input += &format!("{}\n{a}", a.len()); }
    child.stdin.take().unwrap().write_all(input.as_bytes()).unwrap();
    let mut out = String::new();
    child.stdout.take().unwrap().read_to_string(&mut out).unwrap();
    child.wait().unwrap();
    assert!(out.starts_with("\u{2}+") && out.ends_with('\u{3}') && out.contains("aneh"), "{out:?}");
}

#[test]
fn server_ftp() {
    let d = tmp("ftp");
    let outside = tmp("ftp-luar");
    fs::write(d.join("halo.txt"), "halo ftp").unwrap();
    fs::write(outside.join("rahasia"), "x").unwrap();
    std::os::unix::fs::symlink(&outside, d.join("keluar")).unwrap();
    let port = ftp::start(&d.to_string_lossy(), 0, "nsfile", "pw123", false).unwrap();
    let base = format!("ftp://127.0.0.1:{port}/");
    let curl = |args: &[&str]| {
        let o = Command::new("curl").args(["-s", "-m", "10", "--noproxy", "*"]).args(args).output().unwrap();
        (o.status.success(), String::from_utf8_lossy(&o.stdout).into_owned())
    };
    let u = ["--user", "nsfile:pw123"];
    assert_eq!(curl(&[u[0], u[1], &format!("{base}halo.txt")]), (true, "halo ftp".into()));
    assert!(curl(&[u[0], u[1], &base]).1.contains("halo.txt"));
    let up = outside.join("rahasia");
    assert!(curl(&[u[0], u[1], "-T", &up.to_string_lossy(), &format!("{base}unggah")]).0);
    assert_eq!(read(&d, "unggah"), "x");
    assert!(!curl(&["--user", "nsfile:salah", &base]).0);
    assert!(!curl(&[u[0], u[1], &format!("{base}keluar/rahasia")]).0, "symlink keluar akar harus ditolak");
    ftp::stop();
    assert!(!curl(&[u[0], u[1], &base]).0);
}

#[test]
fn mount_terdalam_menang() {
    use nscore::system::find_mount;
    let table = "rootfs / rootfs rw 0 0\n/dev/root / ext4 ro,seclabel 0 0\n/dev/block/dm-1 /vendor erofs ro 0 0\n";
    let m = find_mount(table, std::path::Path::new("/system/build.prop")).unwrap();
    assert_eq!((m.point.as_str(), m.fstype.as_str(), m.readonly), ("/", "ext4", true));
    assert_eq!(find_mount(table, std::path::Path::new("/vendor/build.prop")).unwrap().fstype, "erofs");
}

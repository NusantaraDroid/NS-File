//! Helper yang dijalankan sebagai user `shell` (ADB) atau root.
//! Argumen lewat stdin ("jumlah\n" lalu "panjang\nbyte...") sehingga tidak ada masalah quoting / injeksi.
//! Keluaran: baris progres "\x01done\x1ftotal\x1fnama\n", lalu "\x02hasil\x03".
use nscore::{ops, system};
use std::io::{self, BufRead, Read, Write};
use std::sync::mpsc;
use std::thread;
use std::time::Duration;

fn number(input: &mut impl BufRead) -> io::Result<usize> {
    let mut l = String::new();
    input.read_line(&mut l)?;
    l.trim().parse().map_err(io::Error::other)
}

fn read_args() -> io::Result<Vec<String>> {
    let mut input = io::stdin().lock();
    let count = number(&mut input)?.min(100_000);
    let mut args = Vec::with_capacity(count);
    for _ in 0..count {
        let mut b = vec![0; number(&mut input)?.min(1 << 20)];
        input.read_exact(&mut b)?;
        args.push(String::from_utf8_lossy(&b).into_owned());
    }
    Ok(args)
}

fn main() {
    let mut args: Vec<String> = std::env::args().skip(1).collect();
    if args == ["-"] { args = read_args().unwrap_or_default(); }
    let (cmd, rest) = args.split_first().map_or(("", &args[..]), |(c, r)| (c.as_str(), r));
    // Sebelum thread reporter dibuat: setns hanya boleh saat proses satu thread.
    if matches!(cmd, "mountinfo" | "remount" | "write_system") || rest.iter().any(|a| system::is_system(a)) {
        system::enter_global_mounts();
    }
    let (stop, stopped) = mpsc::channel::<()>();
    let reporter = thread::spawn(move || {
        let mut last = String::new();
        while stopped.recv_timeout(Duration::from_millis(300)) == Err(mpsc::RecvTimeoutError::Timeout) {
            let p = ops::progress();
            if p == last { continue; }
            let mut out = io::stdout().lock();
            // Gagal menulis = aplikasi menutup stream -> batalkan operasi.
            if writeln!(out, "\u{1}{p}").and_then(|_| out.flush()).is_err() { ops::cancel(); }
            last = p;
        }
    });
    let result = ops::run(cmd, rest);
    let _ = stop.send(());
    let _ = reporter.join();
    let _ = write!(io::stdout().lock(), "\u{2}{result}\u{3}");
}

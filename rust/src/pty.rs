//! Shell asli di pseudo-terminal (PTY): job control, Ctrl+C, vim/top jalan seperti di terminal sungguhan.
use std::ffi::CString;
use std::io;

fn winsize(rows: u16, cols: u16) -> libc::winsize {
    libc::winsize { ws_row: rows, ws_col: cols, ws_xpixel: 0, ws_ypixel: 0 }
}

fn cstrings(v: &[String]) -> Vec<CString> {
    v.iter().filter_map(|s| CString::new(s.as_str()).ok()).collect()
}

/// Mengembalikan (fd master, pid).
pub fn spawn(argv: &[String], env: &[String], cwd: &str, rows: u16, cols: u16) -> io::Result<(i32, i32)> {
    // Semua alokasi dilakukan SEBELUM fork: proses anak hanya boleh memanggil fungsi async-signal-safe.
    let args = cstrings(argv);
    let envs = cstrings(env);
    let cwd = CString::new(cwd).unwrap_or_default();
    if args.is_empty() { return Err(io::Error::other("Perintah kosong")); }
    let mut argp: Vec<*const libc::c_char> = args.iter().map(|s| s.as_ptr()).collect();
    let mut envp: Vec<*const libc::c_char> = envs.iter().map(|s| s.as_ptr()).collect();
    argp.push(std::ptr::null());
    envp.push(std::ptr::null());
    unsafe {
        let master = libc::posix_openpt(libc::O_RDWR | libc::O_NOCTTY);
        if master < 0 { return Err(io::Error::last_os_error()); }
        libc::fcntl(master, libc::F_SETFD, libc::FD_CLOEXEC);
        let mut name = [0 as libc::c_char; 128];
        if libc::grantpt(master) != 0 || libc::unlockpt(master) != 0
            || libc::ptsname_r(master, name.as_mut_ptr(), name.len()) != 0
        {
            let e = io::Error::last_os_error();
            libc::close(master);
            return Err(e);
        }
        let ws = winsize(rows, cols);
        libc::ioctl(master, libc::TIOCSWINSZ as _, &ws);
        let pid = libc::fork();
        if pid < 0 {
            let e = io::Error::last_os_error();
            libc::close(master);
            return Err(e);
        }
        if pid == 0 {
            let mut set: libc::sigset_t = std::mem::zeroed();
            libc::sigemptyset(&mut set);
            libc::sigprocmask(libc::SIG_SETMASK, &set, std::ptr::null_mut());
            for s in [libc::SIGPIPE, libc::SIGINT, libc::SIGQUIT, libc::SIGTERM, libc::SIGHUP, libc::SIGCHLD] {
                libc::signal(s, libc::SIG_DFL);
            }
            libc::setsid();
            let slave = libc::open(name.as_ptr(), libc::O_RDWR);
            if slave < 0 { libc::_exit(126); }
            libc::ioctl(slave, libc::TIOCSCTTY as _, 0);
            libc::dup2(slave, 0);
            libc::dup2(slave, 1);
            libc::dup2(slave, 2);
            if slave > 2 { libc::close(slave); }
            libc::close(master);
            libc::chdir(cwd.as_ptr());
            libc::execve(argp[0], argp.as_ptr(), envp.as_ptr());
            libc::_exit(127);
        }
        Ok((master, pid))
    }
}

/// -1 berarti shell sudah selesai.
pub fn read(fd: i32, buf: &mut [u8]) -> isize {
    loop {
        let n = unsafe { libc::read(fd, buf.as_mut_ptr().cast(), buf.len()) };
        if n < 0 && io::Error::last_os_error().kind() == io::ErrorKind::Interrupted { continue; }
        return if n <= 0 { -1 } else { n };
    }
}

pub fn write(fd: i32, mut data: &[u8]) {
    while !data.is_empty() {
        let n = unsafe { libc::write(fd, data.as_ptr().cast(), data.len()) };
        if n <= 0 { return; }
        data = &data[n as usize..];
    }
}

pub fn resize(fd: i32, rows: u16, cols: u16) {
    let ws = winsize(rows, cols);
    unsafe { libc::ioctl(fd, libc::TIOCSWINSZ as _, &ws) };
}

pub fn kill(pid: i32) {
    if pid > 1 {
        unsafe {
            libc::kill(-pid, libc::SIGHUP);
            libc::kill(-pid, libc::SIGKILL);
        }
    }
}

/// Tutup fd dan ambil kode keluar. Panggil sekali, setelah read() mengembalikan -1.
pub fn finish(fd: i32, pid: i32) -> i32 {
    unsafe {
        libc::close(fd);
        let mut status = 0;
        if libc::waitpid(pid, &mut status, 0) != pid { return -1; }
        if libc::WIFEXITED(status) { libc::WEXITSTATUS(status) } else { 128 + libc::WTERMSIG(status) }
    }
}

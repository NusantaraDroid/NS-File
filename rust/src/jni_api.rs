//! Jembatan JNI untuk `com.example.nsfile.core.Native`.
use crate::{ftp, ops, pty, term::Term};
use jni::objects::{JByteArray, JClass, JObjectArray, JString};
use jni::sys::{jboolean, jint, jintArray, jlong, jstring};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::Mutex;

fn get(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(Into::into).unwrap_or_default()
}
fn put(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}
fn strings(env: &mut JNIEnv, a: &JObjectArray) -> Vec<String> {
    let n = env.get_array_length(a).unwrap_or(0);
    (0..n).map(|i| {
        let o = env.get_object_array_element(a, i).map(JString::from).unwrap_or_default();
        let s = get(env, &o);
        let _ = env.delete_local_ref(o);
        s
    }).collect()
}

#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_call(mut env: JNIEnv, _: JClass, cmd: JString, args: JObjectArray) -> jstring {
    let cmd = get(&mut env, &cmd);
    let args = strings(&mut env, &args);
    let out = catch_unwind(|| ops::run(&cmd, &args)).unwrap_or_else(|_| "!Kesalahan internal".into());
    put(&mut env, &out)
}
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_progress(mut env: JNIEnv, _: JClass) -> jstring {
    put(&mut env, &ops::progress())
}
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_cancel(_: JNIEnv, _: JClass) {
    ops::cancel()
}

// ---- PTY ----
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_ptySpawn(mut env: JNIEnv, _: JClass, argv: JObjectArray, envp: JObjectArray, cwd: JString, rows: jint, cols: jint) -> jlong {
    let (argv, envp, cwd) = (strings(&mut env, &argv), strings(&mut env, &envp), get(&mut env, &cwd));
    match pty::spawn(&argv, &envp, &cwd, rows as u16, cols as u16) {
        Ok((fd, pid)) => (pid as i64) << 32 | fd as i64,
        Err(_) => -1,
    }
}
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_ptyRead(env: JNIEnv, _: JClass, fd: jint, out: JByteArray) -> jint {
    let mut buf = [0u8; 8192];
    let len = env.get_array_length(&out).map_or(0, |n| n as usize).min(buf.len());
    let n = pty::read(fd, &mut buf[..len]);
    if n > 0 {
        let signed: Vec<i8> = buf[..n as usize].iter().map(|&b| b as i8).collect();
        if env.set_byte_array_region(&out, 0, &signed).is_err() { return -1; }
    }
    n as jint
}
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_ptyWrite(env: JNIEnv, _: JClass, fd: jint, data: JByteArray) {
    if let Ok(d) = env.convert_byte_array(&data) { pty::write(fd, &d) }
}
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_ptyResize(_: JNIEnv, _: JClass, fd: jint, rows: jint, cols: jint) {
    pty::resize(fd, rows as u16, cols as u16)
}
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_ptyKill(_: JNIEnv, _: JClass, pid: jint) {
    pty::kill(pid)
}
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_ptyFinish(_: JNIEnv, _: JClass, fd: jint, pid: jint) -> jint {
    pty::finish(fd, pid)
}

// ---- Layar terminal. Handle dibuat/dibebaskan oleh Kotlin, yang menjamin tidak dipakai setelah free. ----
fn with<R>(h: jlong, default: R, f: impl FnOnce(&mut Term) -> R) -> R {
    let Some(m) = (unsafe { (h as *const Mutex<Term>).as_ref() }) else { return default };
    catch_unwind(AssertUnwindSafe(|| f(&mut m.lock().unwrap_or_else(|e| e.into_inner())))).unwrap_or(default)
}
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_termNew(_: JNIEnv, _: JClass, rows: jint, cols: jint) -> jlong {
    Box::into_raw(Box::new(Mutex::new(Term::new(rows as u16, cols as u16)))) as jlong
}
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_termFeed(env: JNIEnv, _: JClass, h: jlong, data: JByteArray, len: jint) {
    if let Ok(d) = env.convert_byte_array(&data) {
        with(h, (), |t| t.feed(&d[..(len.max(0) as usize).min(d.len())]))
    }
}
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_termResize(_: JNIEnv, _: JClass, h: jlong, rows: jint, cols: jint) {
    with(h, (), |t| t.resize(rows as u16, cols as u16))
}
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_termScroll(_: JNIEnv, _: JClass, h: jlong, offset: jint) -> jint {
    with(h, 0, |t| t.scroll(offset.max(0) as usize) as jint)
}
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_termSnapshot(env: JNIEnv, _: JClass, h: jlong) -> jintArray {
    let v = with(h, Vec::new(), |t| t.snapshot());
    let Ok(a) = env.new_int_array(v.len() as i32) else { return std::ptr::null_mut() };
    let _ = env.set_int_array_region(&a, 0, &v);
    a.into_raw()
}
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_termFree(_: JNIEnv, _: JClass, h: jlong) {
    if h != 0 { drop(unsafe { Box::from_raw(h as *mut Mutex<Term>) }) }
}

// ---- FTP ----
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_ftpStart(mut env: JNIEnv, _: JClass, root: JString, port: jint, user: JString, pass: JString, readonly: jboolean) -> jstring {
    let (root, user, pass) = (get(&mut env, &root), get(&mut env, &user), get(&mut env, &pass));
    let out = match ftp::start(&root, port as u16, &user, &pass, readonly != 0) {
        Ok(p) => format!("+{p}"),
        Err(e) => format!("!{e}"),
    };
    put(&mut env, &out)
}
#[no_mangle]
pub extern "system" fn Java_com_example_nsfile_core_Native_ftpStop(_: JNIEnv, _: JClass) {
    ftp::stop()
}

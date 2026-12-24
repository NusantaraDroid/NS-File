package com.example.nsfile.core

/** Fungsi native di rust/src/jni_api.rs. */
object Native {
    init { System.loadLibrary("nscore") }

    @JvmStatic external fun call(cmd: String, args: Array<String>): String
    @JvmStatic external fun progress(): String
    @JvmStatic external fun cancel()

    @JvmStatic external fun ptySpawn(argv: Array<String>, env: Array<String>, cwd: String, rows: Int, cols: Int): Long
    @JvmStatic external fun ptyRead(fd: Int, out: ByteArray): Int
    @JvmStatic external fun ptyWrite(fd: Int, data: ByteArray)
    @JvmStatic external fun ptyResize(fd: Int, rows: Int, cols: Int)
    @JvmStatic external fun ptyKill(pid: Int)
    @JvmStatic external fun ptyFinish(fd: Int, pid: Int): Int

    @JvmStatic external fun termNew(rows: Int, cols: Int): Long
    @JvmStatic external fun termFeed(handle: Long, data: ByteArray, len: Int)
    @JvmStatic external fun termResize(handle: Long, rows: Int, cols: Int)
    @JvmStatic external fun termScroll(handle: Long, offset: Int): Int
    @JvmStatic external fun termSnapshot(handle: Long): IntArray?
    @JvmStatic external fun termFree(handle: Long)

    @JvmStatic external fun ftpStart(root: String, port: Int, user: String, pass: String, readonly: Boolean): String
    @JvmStatic external fun ftpStop()
}

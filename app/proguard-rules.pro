-dontobfuscate
# Pustaka ADB/TLS memakai refleksi.
-keep class io.github.muntashirakon.** { *; }
-keep class org.conscrypt.** { *; }
-keep class org.bouncycastle.** { *; }
-keep class android.sun.** { *; }
# Dipanggil lewat JNI.
-keep class id.web.azx.nsfile.core.Native { *; }
# Kelas opsional yang tidak ada di Android.
-ignorewarnings

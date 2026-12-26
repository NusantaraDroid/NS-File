package id.web.azx.nsfile.adb

import android.content.Context
import android.os.Build
import id.web.azx.nsfile.core.NsException
import id.web.azx.nsfile.core.Prefs
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.flow.MutableStateFlow
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private class Manager(private val key: PrivateKey, private val cert: Certificate) : AbsAdbConnectionManager() {
    init {
        setApi(Build.VERSION.SDK_INT)
        // Tanpa pairing, pengguna perlu waktu untuk menekan "Izinkan" di dialog.
        setTimeout(if (Adb.wireless) 8 else 30, TimeUnit.SECONDS)
    }
    override fun getPrivateKey(): PrivateKey = key
    override fun getCertificate(): Certificate = cert
    override fun getDeviceName(): String = "NSFile"
}

/** Klien ADB di dalam aplikasi (cara kerja Shizuku): pairing lewat debugging nirkabel ke HP ini sendiri. */
object Adb {
    val connected = MutableStateFlow(false)
    /** Debugging nirkabel baru ada di Android 11. Di bawahnya pakai `adb tcpip` pada port tetap. */
    val wireless = Build.VERSION.SDK_INT >= 30
    private const val TCP_PORT = 5555
    private var manager: Manager? = null

    @Synchronized
    private fun manager(context: Context): Manager = manager ?: run {
        val keyFile = File(context.filesDir, "adb.key")
        val certFile = File(context.filesDir, "adb.crt")
        if (!keyFile.exists() || !certFile.exists()) createKey(keyFile, certFile)
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
        val cert = certFile.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        Manager(key, cert).also { manager = it }
    }

    internal fun createKey(keyFile: File, certFile: File) {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val name = X500Name("CN=NS-File")
        val now = System.currentTimeMillis()
        val builder = JcaX509v3CertificateBuilder(name, BigInteger.valueOf(now), Date(now - 86_400_000L),
            Date(now + 20L * 365 * 86_400_000L), name, pair.public)
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(pair.private)
        keyFile.writeBytes(pair.private.encoded)
        certFile.writeBytes(JcaX509CertificateConverter().getCertificate(builder.build(signer)).encoded)
    }

    fun isConnected(): Boolean = connected.value && manager?.isConnected == true

    fun lost() {
        if (manager?.isConnected != true) connected.value = false
    }

    /** Cari port layanan lewat mDNS. */
    private fun discover(context: Context, type: String, millis: Long): Int? {
        val port = AtomicInteger(-1)
        val latch = CountDownLatch(1)
        val mdns = AdbMdns(context, type) { _, p ->
            if (p > 0) {
                port.set(p)
                latch.countDown()
            }
        }
        mdns.start()
        try {
            latch.await(millis, TimeUnit.MILLISECONDS)
        } finally {
            mdns.stop()
        }
        return port.get().takeIf { it > 0 }
    }

    /** Blocking. [port] null = dicari otomatis. */
    fun pair(context: Context, code: String, port: Int? = null) {
        if (!code.matches(Regex("\\d{6}"))) throw NsException("Kode pairing harus 6 angka")
        val p = port ?: discover(context, AdbMdns.SERVICE_TYPE_TLS_PAIRING, 4000)
            ?: throw NsException("Dialog \"Sambungkan perangkat dengan kode\" harus tetap terbuka")
        manager(context).pair("127.0.0.1", p, code)
    }

    /** Blocking. */
    @Synchronized
    fun connect(context: Context, port: Int? = null) {
        if (isConnected()) return
        val m = manager(context)
        try {
            runCatching { m.disconnect() }
            val p = port ?: if (!wireless) TCP_PORT else discover(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT, 4000)
                ?: throw NsException("Debugging nirkabel tidak ditemukan. Nyalakan dulu (butuh Wi-Fi).")
            if (!m.connect("127.0.0.1", p) && !m.isConnected) {
                throw NsException(if (wireless) "Gagal tersambung"
                    else "Belum diizinkan. Pilih Izinkan di dialog debugging USB, lalu sambungkan lagi.")
            }
        } catch (e: AdbPairingRequiredException) {
            throw NsException("Belum di-pairing")
        } catch (e: IOException) {
            throw NsException(if (wireless) "Gagal tersambung: ${e.message}"
                else "Gagal tersambung. Jalankan dulu \"adb tcpip 5555\" dari PC.")
        }
        connected.value = true
        Prefs(context).adbAuto = true
    }

    fun disconnect(context: Context) {
        runCatching { manager?.disconnect() }
        connected.value = false
        Prefs(context).adbAuto = false
    }

    fun open(destination: String): AdbStream = manager?.openStream(destination) ?: throw IOException("Belum tersambung")

    /** Satu perintah shell, hasil gabungan stdout+stderr. */
    fun exec(command: String): String = open("exec:($command) 2>&1; printf '\\003'").use { s ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = try { s.read(buf, 0, buf.size) } catch (e: IOException) { -1 }
            if (n < 0) break
            out.write(buf, 0, n)
            if (n > 0 && buf[n - 1] == 3.toByte()) break
        }
        out.toString("UTF-8").removeSuffix("\u0003").trim()
    }
}

package id.web.azx.nsfile.core

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

data class Job(val title: String, val done: Long = 0, val total: Long = 0, val name: String = "", val quiet: Boolean = false)

/** Operasi panjang hidup di luar Activity, jadi tidak putus saat layar berganti. */
object Ops {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val job = MutableStateFlow<Job?>(null)
    val message = MutableStateFlow<String?>(null)
    val changes = MutableStateFlow(0)
    @Volatile var cancelled = false

    fun say(text: String) { message.value = text }
    fun refresh() = changes.update { it + 1 }

    fun run(title: String, work: ((Progress) -> Unit) -> Unit, after: () -> Unit = {}) =
        start(title, false, work, after)

    /** Seperti [run], tapi tanpa dialog: halaman pemanggil menampilkan progresnya sendiri. */
    fun background(title: String, work: ((Progress) -> Unit) -> Unit, after: () -> Unit = {}) =
        start(title, true, work, after)

    private fun start(title: String, quiet: Boolean, work: ((Progress) -> Unit) -> Unit, after: () -> Unit) {
        job.value?.let { return say(if (it.quiet) "${it.title} masih berjalan" else "Tunggu operasi sebelumnya selesai") }
        cancelled = false
        job.value = Job(title, quiet = quiet)
        KeepAlive.update()
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    work { p -> job.value = Job(title, p.done, p.total, p.name, quiet) }
                }
                after()
            } catch (e: Exception) {
                say(if (cancelled) "Dibatalkan" else e.message ?: "Gagal")
            } finally {
                job.value = null
                KeepAlive.update()
                refresh()
            }
        }
    }

    /** Jalankan satu perintah file sebagai operasi panjang. */
    fun command(title: String, cmd: String, args: List<String>, after: (String) -> Unit = {}) {
        var out = ""
        run(title, { report -> out = Engine.call(cmd, args, report) }) { after(out) }
    }

    fun cancel() {
        cancelled = true
        Engine.cancel()
    }
}

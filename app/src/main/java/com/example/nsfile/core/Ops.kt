package com.example.nsfile.core

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

data class Job(val title: String, val done: Long = 0, val total: Long = 0, val name: String = "")

/** Operasi panjang hidup di luar Activity, jadi tidak putus saat layar berganti. */
object Ops {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val job = MutableStateFlow<Job?>(null)
    val message = MutableStateFlow<String?>(null)
    val changes = MutableStateFlow(0)
    @Volatile var cancelled = false

    fun say(text: String) { message.value = text }
    fun refresh() = changes.update { it + 1 }

    fun run(title: String, work: ((Progress) -> Unit) -> Unit, after: () -> Unit = {}) {
        if (job.value != null) return say("Tunggu operasi sebelumnya selesai")
        cancelled = false
        job.value = Job(title)
        KeepAlive.update()
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    work { p -> job.value = Job(title, p.done, p.total, p.name) }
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

package app.lectura.data

import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Crash reports that reach the Mac without adb (docs/build-and-release.md, «Crash reports»).
 *
 * [install] puts a default uncaught-exception handler in front of Android's: it writes the stack trace with the time,
 * app version, thread and [breadcrumb] to `filesDir/crashes/crash-<time>.txt` (the last [MAX_PENDING] are kept) and
 * to `last.txt`, then hands the crash on, so Android still closes the app as usual. [ProgressSync] sends the pending
 * files to the home server (`POST /crash`) and deletes each one only after a 2xx. `last.txt` stays for the «Данные»
 * dialog.
 */
class CrashReports(val dir: File, private val now: () -> Long = System::currentTimeMillis) {

    fun install(version: String) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                record(version, thread.name, error)
            } catch (_: Throwable) {
                // Never let the report hide the crash itself.
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Write a report; returns the pending file. */
    fun record(version: String, thread: String, error: Throwable): File {
        val text = report(version, thread, error)
        dir.mkdirs()
        val at = now()
        var f = File(dir, "crash-${FILE_TIME.get()!!.format(Date(at))}.txt")
        var n = 1
        while (f.exists()) f = File(dir, "crash-${FILE_TIME.get()!!.format(Date(at))}-${n++}.txt")
        f.writeText(text)
        File(dir, LAST).writeText(text)
        pending().dropLast(MAX_PENDING).forEach { it.delete() }
        return f
    }

    fun report(version: String, thread: String, error: Throwable): String {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        return buildString {
            append("time: ").append(TEXT_TIME.get()!!.format(Date(now()))).append('\n')
            append("version: ").append(version).append('\n')
            append("device: ").append(device()).append('\n')
            append("thread: ").append(thread).append('\n')
            if (breadcrumb.isNotBlank()) append("breadcrumb: ").append(breadcrumb).append('\n')
            append('\n')
            append(trace.take(MAX_TRACE))
        }
    }

    /** Reports not sent yet, oldest first. */
    fun pending(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.startsWith("crash-") && f.name.endsWith(".txt") }
            .orEmpty().sortedBy { it.name }

    /** The latest crash (sent or not), for the «Данные» dialog; null — none. */
    fun last(): File? = File(dir, LAST).takeIf { it.isFile }

    /**
     * Send pending reports oldest first with [post] (true — the Mac took it, HTTP 2xx), deleting each one only then.
     * Stops at the first failure: the next sync tries again. Returns how many were sent.
     */
    fun send(post: (String) -> Boolean): Int {
        var sent = 0
        for (f in pending()) {
            val ok = try {
                post(f.readText())
            } catch (e: Exception) {
                runCatching { Log.i(TAG, "crash report not sent: ${e.message}") }
                false
            }
            if (!ok) break
            f.delete()
            sent++
        }
        return sent
    }

    companion object {
        private const val TAG = "CrashReports"
        const val MAX_PENDING = 20
        private const val MAX_TRACE = 60_000
        private const val LAST = "last.txt"

        /**
         * What the user was doing, written into the report: cheap, set where a crash is likely
         * (e.g. «word picture: para» from the card picture).
         */
        @Volatile var breadcrumb: String = ""

        fun note(what: String) {
            breadcrumb = what.take(200)
        }

        private val FILE_TIME = ThreadLocal.withInitial { SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US) }
        private val TEXT_TIME = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US) }

        private fun device(): String =
            runCatching { "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" }
                .getOrNull() ?: "?"
    }
}

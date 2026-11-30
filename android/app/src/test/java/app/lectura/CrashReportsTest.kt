package app.lectura

import app.lectura.data.CrashReports
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CrashReportsTest {
    private val dir: File = Files.createTempDirectory("crashes").toFile()
    private var now = 1_700_000_000_000L
    private val reports = CrashReports(dir, now = { now })

    @After fun tearDown() {
        dir.deleteRecursively()
        CrashReports.breadcrumb = ""
    }

    @Test
    fun reportHasVersionThreadBreadcrumbAndTrace() {
        CrashReports.note("word picture: para")
        val f = reports.record("0.16.3 (52)", "main", IllegalArgumentException("boom"))
        val text = f.readText()
        assertTrue(text.contains("version: 0.16.3 (52)"))
        assertTrue(text.contains("thread: main"))
        assertTrue(text.contains("breadcrumb: word picture: para"))
        assertTrue(text.contains("java.lang.IllegalArgumentException: boom"))
        assertTrue(text.contains("at app.lectura.CrashReportsTest"))
        assertEquals(text, reports.last()!!.readText())
    }

    @Test
    fun keepsOnlyTheLastTwenty() {
        repeat(25) {
            now += 1000
            reports.record("v", "main", RuntimeException("crash $it"))
        }
        val pending = reports.pending()
        assertEquals(CrashReports.MAX_PENDING, pending.size)
        assertTrue(pending.first().readText().contains("crash 5"))
        assertTrue(reports.last()!!.readText().contains("crash 24"))
    }

    @Test
    fun sameMillisecondDoesNotOverwrite() {
        reports.record("v", "main", RuntimeException("a"))
        reports.record("v", "main", RuntimeException("b"))
        assertEquals(2, reports.pending().size)
    }

    @Test
    fun sendDeletesOnlyAcceptedAndStopsAtFirstFailure() {
        repeat(3) {
            now += 1000
            reports.record("v", "main", RuntimeException("crash $it"))
        }
        val got = mutableListOf<String>()
        assertEquals(1, reports.send { text -> got += text; got.size == 1 }) // the Mac takes the first one, then fails
        assertEquals(2, got.size)
        assertEquals(2, reports.pending().size)
        assertTrue(got[0].contains("crash 0"))

        assertEquals(0, reports.send { error("no network") })
        assertEquals(2, reports.pending().size)

        assertEquals(2, reports.send { true })
        assertEquals(0, reports.pending().size)
        assertTrue(reports.last()!!.isFile) // stays for the «Данные» dialog
    }

    @Test
    fun handlerWritesAndDelegates() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        var delegated: Throwable? = null
        Thread.setDefaultUncaughtExceptionHandler { _, e -> delegated = e }
        try {
            reports.install("v")
            val t = Thread { throw IllegalStateException("in thread") }
            t.name = "worker-1"
            t.start()
            t.join()
            assertTrue(delegated is IllegalStateException)
            val text = reports.pending().single().readText()
            assertTrue(text.contains("thread: worker-1"))
            assertTrue(text.contains("IllegalStateException: in thread"))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }
}

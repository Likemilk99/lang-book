package app.lectura

import app.lectura.data.StudyKind
import app.lectura.data.StudyStats
import app.lectura.data.StudyTime
import app.lectura.data.StudyTimer
import app.lectura.data.dayOf
import app.lectura.data.hoursMinutes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StudyTimerTest {
    @Test
    fun routesMapToKinds() {
        assertEquals(StudyKind.REVIEW, StudyKind.ofRoute("review"))
        assertEquals(StudyKind.PAIRS, StudyKind.ofRoute("pairs"))
        assertEquals(StudyKind.GRAMMAR, StudyKind.ofRoute("grammar"))
        assertEquals(StudyKind.GRAMMAR, StudyKind.ofRoute("grammar/{id}/practice"))
        assertEquals(StudyKind.READING, StudyKind.ofRoute("reader/{id}"))
        assertEquals(StudyKind.READING, StudyKind.ofRoute("questions/{id}/{ch}"))
        assertEquals(StudyKind.LISTENING, StudyKind.ofRoute("listen"))
        assertEquals(StudyKind.LISTENING, StudyKind.ofRoute("lessons"))
        assertEquals(StudyKind.SPEAKING, StudyKind.ofRoute("speak/{id}/{ch}/{mode}"))
        assertEquals(StudyKind.SPEAKING, StudyKind.ofRoute("phrasebook/{level}/{theme}/train"))
        assertEquals(StudyKind.SPEAKING, StudyKind.ofRoute("scenario/{id}/{step}"))
        assertEquals(StudyKind.SPEAKING, StudyKind.ofRoute("mine/train"))
        assertEquals(StudyKind.CHAT, StudyKind.ofRoute("chat"))
        for (r in listOf(null, "home", "talk", "vocab", "stats", "library", "settings", "progress", "mine", "bookstats/{id}")) {
            assertNull(r, StudyKind.ofRoute(r))
        }
    }

    @Test
    fun keysAreStable() {
        assertEquals(
            listOf("review", "pairs", "grammar", "reading", "listening", "speaking", "chat"),
            StudyKind.entries.map { it.key },
        )
    }

    @Test
    fun creditStopsAfterIdle() {
        val idle = StudyTimer.IDLE_MS
        assertEquals(5_000L, StudyTimer.credit(5_000, 1_000, false))
        // the touch was 2 s short of the idle limit at the tick before: only those 2 s count
        assertEquals(2_000L, StudyTimer.credit(5_000, idle + 3_000, false))
        assertEquals(0L, StudyTimer.credit(5_000, idle + 10_000, false))
        // the narrator reads: it counts without touches
        assertEquals(5_000L, StudyTimer.credit(5_000, idle * 10, true))
        // a frozen process: at most two ticks
        assertEquals(2 * StudyTimer.TICK_MS, StudyTimer.credit(60_000, 0, true))
        assertEquals(0L, StudyTimer.credit(-5, 0, true))
    }

    @Test
    fun statsTodayAndAverages() {
        val min = 60_000L
        val rows = listOf(
            StudyTime("2026-12-05", "grammar", 20 * min),
            StudyTime("2026-12-05", "reading", 10 * min),
            StudyTime("2026-12-06", "grammar", 10 * min),
            StudyTime("2026-12-06", "chat", 5 * min),
            StudyTime("2026-12-06", "old-kind", 99 * min), // unknown kinds are left out
            StudyTime("2026-12-04", "review", 0),           // empty rows don't make a study day
        )
        val s = StudyStats.of(rows, "2026-12-06")
        assertEquals(15 * min, s.todayMs)
        assertEquals(listOf(StudyKind.GRAMMAR to 10 * min, StudyKind.CHAT to 5 * min), s.today)
        assertEquals(2, s.days)
        assertEquals(45 * min, s.totalMs)
        assertEquals(22 * min + 30_000, s.averageMs)
        assertEquals(listOf(StudyKind.GRAMMAR, StudyKind.READING, StudyKind.CHAT), s.byKind.map { it.kind })
        assertEquals(15 * min, s.byKind.first().averageMs)
        assertEquals(0, StudyStats.of(emptyList(), "2026-12-06").days)
    }

    @Test
    fun hoursAndMinutes() {
        assertEquals(0 to 0, hoursMinutes(59_000))
        assertEquals(0 to 35, hoursMinutes(35 * 60_000L))
        assertEquals(1 to 5, hoursMinutes(65 * 60_000L + 30_000))
    }

    @Test
    fun timerCountsOnlyStudyScreensInFront() = runTest {
        val start = 1_796_500_000_000L
        val written = HashMap<Pair<String, String>, Long>()
        var playing = false
        val timer = StudyTimer(
            scope = this as TestScope,
            write = { d, k, ms -> written[d to k] = (written[d to k] ?: 0) + ms },
            mediaActive = { playing },
            clock = { start + testScheduler.currentTime },
        )
        val day = dayOf(start)
        timer.onRoute("home")
        timer.onResume()
        advanceTimeBy(60_000); runCurrent()
        timer.onRoute("grammar/{id}/practice")
        advanceTimeBy(60_000); runCurrent()
        timer.onRoute("home") // leaving writes the grammar minute
        runCurrent()
        assertEquals(60_000L, written[day to "grammar"])

        // reading with nothing playing: counts until 2 min after the last touch, then stops
        timer.onRoute("reader/{id}")
        advanceTimeBy(10 * 60_000); runCurrent()
        timer.onPause()
        runCurrent()
        assertEquals(StudyTimer.IDLE_MS, written[day to "reading"])

        // the narrator reads in front: all of it counts; in the background nothing
        playing = true
        timer.onResume()
        advanceTimeBy(5 * 60_000); runCurrent()
        timer.onPause()
        advanceTimeBy(5 * 60_000); runCurrent()
        timer.onResume()
        timer.onRoute("home")
        runCurrent()
        assertEquals(StudyTimer.IDLE_MS + 5 * 60_000, written[day to "reading"])
        timer.onPause()
        runCurrent()
    }
}

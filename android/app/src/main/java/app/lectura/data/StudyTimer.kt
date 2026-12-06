package app.lectura.data

import androidx.annotation.StringRes
import app.lectura.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A kind of study counted in «Время занятий». [key] is stored in Room (`study_time.kind`): never change it. */
enum class StudyKind(val key: String, @StringRes val label: Int, val emoji: String) {
    REVIEW("review", R.string.time_kind_review, "🔁"),
    PAIRS("pairs", R.string.time_kind_pairs, "⏱"),
    GRAMMAR("grammar", R.string.time_kind_grammar, "📐"),
    READING("reading", R.string.time_kind_reading, "📖"),
    LISTENING("listening", R.string.time_kind_listening, "🎧"),
    SPEAKING("speaking", R.string.time_kind_speaking, "🗣"),
    CHAT("chat", R.string.time_kind_chat, "💬"),
    ;

    companion object {
        fun of(key: String): StudyKind? = entries.firstOrNull { it.key == key }

        /**
         * The kind of study of a screen (its navigation route pattern), null — not a study screen (home, the tabs'
         * menus, the library, the dictionary, settings).
         */
        fun ofRoute(route: String?): StudyKind? {
            val r = route ?: return null
            return when {
                r == "review" -> REVIEW
                r == "pairs" -> PAIRS
                r == "grammar" || r.startsWith("grammar/") -> GRAMMAR
                r.startsWith("reader/") || r.startsWith("questions/") -> READING
                r == "listen" || r == "lessons" -> LISTENING
                r.startsWith("speak/") || r.startsWith("phrasebook/") || r.startsWith("scenario/") || r == "mine/train" -> SPEAKING
                r == "chat" -> CHAT
                else -> null
            }
        }
    }
}

/**
 * Counts the time actually spent on study screens: while the app is in front, a study screen is open and the learner
 * is busy — touched the screen within [IDLE_MS], or the narrator / a lesson is playing. Time is added in ticks and
 * written through [UserData.addStudyTime] every [FLUSH_MS], on a screen change and when the app goes away.
 */
class StudyTimer(
    private val scope: CoroutineScope,
    private val write: suspend (day: String, kind: String, ms: Long) -> Unit,
    private val mediaActive: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var kind: StudyKind? = null
    private var resumed = false
    private var lastInteraction = 0L
    private var lastTick = 0L
    private var job: Job? = null
    private val pending = HashMap<Pair<String, String>, Long>()
    private val lock = Mutex()
    private var lastFlush = 0L

    @Synchronized
    fun onRoute(route: String?) {
        val k = StudyKind.ofRoute(route)
        if (k == kind) return
        tick()
        kind = k
        lastInteraction = clock() // opening a screen is an action
        restart()
        flushSoon()
    }

    @Synchronized
    fun onResume() {
        resumed = true
        lastInteraction = clock()
        restart()
    }

    @Synchronized
    fun onPause() {
        tick()
        resumed = false
        restart()
        flushSoon()
    }

    /** A touch or a key: the learner is here. */
    fun onInteraction() {
        lastInteraction = clock()
    }

    @Synchronized
    private fun restart() {
        job?.cancel()
        job = null
        lastTick = clock()
        if (!resumed || kind == null) return
        job = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                synchronized(this@StudyTimer) { tick() }
                if (clock() - lastFlush >= FLUSH_MS) flush()
            }
        }
    }

    /** Credit the time since the last tick to the current screen, if it counts. */
    private fun tick() {
        val now = clock()
        val k = kind
        if (resumed && k != null) {
            val ms = credit(now - lastTick, now - lastInteraction, mediaActive())
            if (ms > 0) {
                val key = dayOf(now) to k.key
                pending[key] = (pending[key] ?: 0) + ms
            }
        }
        lastTick = now
    }

    private fun flushSoon() {
        scope.launch { flush() }
    }

    /** Write what was counted. */
    suspend fun flush() = lock.withLock {
        val batch = synchronized(this) {
            lastFlush = clock()
            HashMap(pending).also { pending.clear() }
        }
        for ((k, ms) in batch) {
            runCatching { write(k.first, k.second, ms) }.onFailure {
                synchronized(this) { pending[k] = (pending[k] ?: 0) + ms } // try again with the next flush
            }
        }
    }

    companion object {
        const val TICK_MS = 5_000L
        const val FLUSH_MS = 30_000L
        /** No touch for this long and nothing playing: the learner stepped away, the time stops. */
        const val IDLE_MS = 2 * 60_000L

        /**
         * How much of the last [elapsed] ms counts: all of it while something plays; otherwise the part within [IDLE_MS]
         * after the last touch ([sinceInteraction] ago). A long gap (the process was frozen) counts at most two ticks.
         */
        fun credit(elapsed: Long, sinceInteraction: Long, mediaActive: Boolean): Long {
            if (elapsed <= 0) return 0
            val busy = if (mediaActive) elapsed else (elapsed - sinceInteraction + IDLE_MS).coerceIn(0, elapsed)
            return minOf(busy, 2 * TICK_MS)
        }
    }
}

/** Study time for the statistics: today by kind, and all days. */
data class StudyStats(
    val todayMs: Long,
    val today: List<Pair<StudyKind, Long>>,
    val totalMs: Long,
    /** Days with any study time. */
    val days: Int,
    /** All time by kind: total and the average per study day. */
    val byKind: List<KindTotal>,
) {
    val averageMs: Long get() = if (days == 0) 0 else totalMs / days

    data class KindTotal(val kind: StudyKind, val totalMs: Long, val averageMs: Long)

    companion object {
        fun of(rows: List<StudyTime>, today: String): StudyStats {
            val known = rows.mapNotNull { r -> StudyKind.of(r.kind)?.let { it to r } }.filter { it.second.ms > 0 }
            val todayByKind = known.filter { it.second.day == today }.groupBy({ it.first }, { it.second.ms })
                .map { (k, v) -> k to v.sum() }.sortedByDescending { it.second }
            val days = known.map { it.second.day }.toSet().size
            val byKind = known.groupBy({ it.first }, { it.second.ms }).map { (k, v) ->
                val total = v.sum()
                KindTotal(k, total, if (days == 0) 0 else total / days)
            }.sortedByDescending { it.totalMs }
            return StudyStats(
                todayMs = todayByKind.sumOf { it.second },
                today = todayByKind,
                totalMs = byKind.sumOf { it.totalMs },
                days = days,
                byKind = byKind,
            )
        }
    }
}

/** Hours and minutes of a duration (rounded down to a minute). */
fun hoursMinutes(ms: Long): Pair<Int, Int> {
    val min = (ms / 60_000).toInt()
    return min / 60 to min % 60
}

package app.lectura.pairs

import androidx.annotation.StringRes
import app.lectura.R
import app.lectura.data.MAX_STAGE
import app.lectura.data.Memory
import app.lectura.data.SavedWord
import app.lectura.review.TextMatch
import kotlin.random.Random

/**
 * «Пары на время»: Spanish words on the left, their Russian translations on the right. Three rounds, each with
 * its own set of words; a round ends when every pair of its set is matched, or the game ends when its time runs out.
 * Recognition at speed, a warm-up; it never moves the review schedule (docs/pairs-game.md).
 * The web version has the same rules in web/src/lib/pairs.ts.
 */
enum class PairsMode(val key: String, @StringRes val label: Int, val roundSeconds: List<Int>) {
    /** Spanish text — Russian text. */
    TEXT("text", R.string.pairs_mode_text, listOf(45, 50, 55)),

    /** Spanish by ear (a speaker button, no text) — Russian text. */
    AUDIO("audio", R.string.pairs_mode_audio, listOf(70, 75, 85)),
    ;

    val totalSeconds: Int get() = roundSeconds.sum()

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key } ?: TEXT
    }
}

enum class Side { ES, RU }

enum class Phase {
    PLAYING,

    /** A round is done, the next one waits for «Начать раунд» (the clock stands). */
    BREAK,
    OVER,
}

/** [fresh] — it came in during the round (not on the round's first board): the cell shows it appearing. */
data class PairItem(val id: Int, val card: SavedWord, val es: String, val ru: String, val fresh: Boolean = false)

data class Pick(val side: Side, val index: Int)

data class PairsState(
    val left: List<PairItem?>,
    val right: List<PairItem?>,
    val phase: Phase = Phase.PLAYING,
    /** 0-based. */
    val round: Int = 0,
    val rounds: Int,
    val roundSize: Int,
    val roundMatched: Int = 0,
    val roundMs: Long,
    val remainingMs: Long,
    val selected: Pick? = null,
    val matched: Int = 0,
    val mistakes: Int = 0,
    val streak: Int = 0,
    /** 10 per pair + the seconds left when a round is done. */
    val points: Int = 0,
    /** Seconds left when the last round was done (shown in the break). */
    val roundBonus: Int = 0,
    /** The pair matched last — shown under the board with the full translation. */
    val last: PairItem? = null,
    /** All rounds done (not ended by the time or «Назад»). */
    val won: Boolean = false,
) {
    val over: Boolean get() = phase == Phase.OVER
}

enum class TapResult { NONE, SELECT, MATCH, MISS }

/** Which saved words a game takes, and how a round avoids pairs that can't be told apart. */
object PairsDeck {
    val ROUND_SIZES = listOf(8, 11, 14)
    const val ROWS = 5
    const val MIN_WORDS = 8

    /** A word matched without a mistake waits this long before it is taken again (unless there is nothing else). */
    const val RECENT_MS = 20 * 60 * 60 * 1000L
    private const val MAX_ES_LENGTH = 24
    private const val MAX_HARD_ON_BOARD = 2
    private const val MAX_HARD_IN_ROUND = 4

    /** Words only (phrases don't fit a button), with a translation, short enough. */
    fun eligible(cards: List<SavedWord>): List<SavedWord> = cards.filter {
        !it.isPhrase && it.ru.isNotBlank() && it.word.isNotBlank() && it.word.length <= MAX_ES_LENGTH
    }

    /**
     * The words of a game split into rounds: ~50 % fading and hard ones (the extra-practice score), ~30 % stages 1–4
     * due soonest, the rest random. Words matched cleanly in the last [RECENT_MS] ([recent]: key → when) go last.
     * The hardest are spread over the rounds; inside a round no two words clash ([conflict]).
     */
    fun rounds(
        cards: List<SavedWord>,
        now: Long,
        recent: Map<String, Long> = emptyMap(),
        rnd: Random = Random.Default,
    ): List<List<SavedWord>> {
        val all = eligible(cards)
        val total = ROUND_SIZES.sum()
        val (stale, fresh) = all.partition { w -> recent[w.key]?.let { it > now - RECENT_MS } == true }
        // The score is computed once per word: a random part inside the comparator breaks the sort.
        val weak = fresh.map { it to weakness(it, now) + rnd.nextDouble(0.0, 0.15) }
            .sortedByDescending { it.second }.take(total / 2).map { it.first }
        val taken = weak.mapTo(HashSet()) { it.key }
        val mid = fresh.filter { it.key !in taken && it.stage in 1..4 }.sortedBy { it.due }.take(total * 3 / 10)
        mid.forEach { taken += it.key }
        val rest = fresh.filter { it.key !in taken }.shuffled(rnd)
        val ordered = weak + mid + rest + stale.sortedBy { recent[it.key] ?: 0L }

        val sets = ROUND_SIZES.map { ArrayList<SavedWord>(it) }
        // Enough words: the round with the most room takes the next one, so the hardest spread over all rounds.
        // Few words: the rounds fill in order (a full first round rather than three thin ones).
        val spread = all.size >= total
        for (w in ordered) {
            if (sets.indices.all { sets[it].size >= ROUND_SIZES[it] }) break
            val open = sets.indices.filter { i -> sets[i].size < ROUND_SIZES[i] && fitsRound(w, sets[i]) }
            val target = (if (spread) open.maxByOrNull { ROUND_SIZES[it] - sets[it].size } else open.firstOrNull()) ?: continue
            sets[target] += w
        }
        return sets.filter { it.isNotEmpty() }.map { it.shuffled(rnd) }
    }

    private fun fitsRound(w: SavedWord, set: List<SavedWord>) =
        set.none { conflict(it, w) } && (!isHard(w) || set.count(::isHard) < MAX_HARD_IN_ROUND)

    private fun weakness(w: SavedWord, now: Long): Double =
        (1 - Memory.recall(w, now)) + 0.15 * w.lapses.coerceAtMost(5) + 0.1 * (MAX_STAGE - w.stage) / MAX_STAGE

    /** A word that keeps failing: at most [MAX_HARD_ON_BOARD] of them on a board, or the game stops being fun. */
    fun isHard(w: SavedWord): Boolean = w.lapses >= 5 || (w.stage == 0 && w.lapses >= 3)

    fun hardFits(w: SavedWord, board: List<SavedWord>): Boolean =
        !isHard(w) || board.count(::isHard) < MAX_HARD_ON_BOARD

    /** The first meaning, to fit a button: «заканчиваться, кончаться» → «заканчиваться». */
    fun shortRu(ru: String): String = ru.split(SEPARATORS).map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ru.trim()

    /** All meanings of a translation, normalized: «звонить, звать» → [звонить, звать]; «(с)делать» → [сделать]. */
    fun meaningsOf(ru: String): List<String> =
        ru.split(SEPARATORS).map { TextMatch.loose(it.replace(PARENS, "")) }.filter { it.isNotBlank() }

    /** Two cards can't share a round when a translation or the Spanish could belong to both (ser/estar → «быть»). */
    fun conflict(a: SavedWord, b: SavedWord): Boolean {
        if (a.key == b.key || TextMatch.loose(a.word) == TextMatch.loose(b.word)) return true
        val ma = meaningsOf(a.ru).toSet()
        return meaningsOf(b.ru).any { it in ma } || TextMatch.loose(shortRu(a.ru)) == TextMatch.loose(shortRu(b.ru))
    }

    private val SEPARATORS = Regex("[,;/]")
    private val PARENS = Regex("[()]")
}

/** One game. Pure logic: time comes in through [tick], so tests drive it. */
class PairsGame(
    private val sets: List<List<SavedWord>>,
    val mode: PairsMode,
    private val rnd: Random = Random.Default,
) {
    private var queue = ArrayDeque<SavedWord>()
    private var nextId = 0

    /** Words missed in this game, by card key (the item tapped first is the one that was being looked for). */
    val missed = LinkedHashMap<String, PairItem>()

    /** Keys of the words matched in this game. */
    val matchedKeys = LinkedHashSet<String>()

    var state: PairsState
        private set

    init {
        require(sets.isNotEmpty()) { "no words" }
        state = PairsState(
            left = emptyList(), right = emptyList(), rounds = sets.size, roundSize = 0, roundMs = 0, remainingMs = 0,
        )
        state = beginRound(state, 0)
    }

    fun roundSize(round: Int) = sets.getOrNull(round)?.size ?: 0

    /** «Начать раунд» after a break. */
    fun nextRound() {
        if (state.phase != Phase.BREAK) return
        state = beginRound(state, state.round + 1)
    }

    private fun beginRound(s: PairsState, round: Int): PairsState {
        val set = sets[round]
        queue = ArrayDeque(set)
        val ms = mode.roundSeconds.getOrElse(round) { mode.roundSeconds.last() } * 1000L
        val empty = List<PairItem?>(minOf(PairsDeck.ROWS, set.size)) { null }
        return refill(
            s.copy(
                left = empty, right = empty, phase = Phase.PLAYING, round = round, roundSize = set.size,
                roundMatched = 0, roundMs = ms, remainingMs = ms, selected = null, last = null,
            ),
            fresh = false,
        )
    }

    fun tick(elapsedMs: Long) {
        val s = state
        if (s.phase != Phase.PLAYING || elapsedMs <= 0) return
        val left = s.remainingMs - elapsedMs
        state = if (left <= 0) s.copy(remainingMs = 0, phase = Phase.OVER, selected = null) else s.copy(remainingMs = left)
    }

    /** Ends the game now («Назад»). */
    fun finish() {
        state = state.copy(phase = Phase.OVER, selected = null)
    }

    fun tap(side: Side, index: Int): TapResult {
        val s = state
        if (s.phase != Phase.PLAYING) return TapResult.NONE
        val item = (if (side == Side.ES) s.left else s.right).getOrNull(index) ?: return TapResult.NONE
        val sel = s.selected
        if (sel == null || sel.side == side) {
            state = s.copy(selected = if (sel == Pick(side, index)) null else Pick(side, index))
            return TapResult.SELECT
        }
        val first = (if (sel.side == Side.ES) s.left else s.right)[sel.index] ?: return TapResult.NONE
        if (first.id == item.id) {
            matchedKeys += item.card.key
            val streak = s.streak + 1
            val bonus = if (streak % STREAK == 0) STREAK_BONUS_MS else 0
            fun List<PairItem?>.cleared() = map { if (it?.id == item.id) null else it }
            val cleared = s.copy(
                left = s.left.cleared(), right = s.right.cleared(), selected = null,
                matched = s.matched + 1, roundMatched = s.roundMatched + 1, streak = streak, last = item,
                remainingMs = s.remainingMs + bonus, points = s.points + POINTS_PER_PAIR,
            )
            // New pairs come in twos: with two new translations it isn't known which one is whose.
            val free = cleared.left.count { it == null }
            var next = if (free >= minOf(REFILL_AT, queue.size)) refill(cleared, fresh = true) else cleared
            if (next.roundMatched >= next.roundSize) {
                val secs = (next.remainingMs / 1000).toInt()
                val last = next.round + 1 >= next.rounds
                next = next.copy(
                    phase = if (last) Phase.OVER else Phase.BREAK,
                    points = next.points + secs, roundBonus = secs, won = last,
                )
            }
            state = next
            return TapResult.MATCH
        }
        missed.getOrPut(first.card.key) { first }
        val left = s.remainingMs - MISS_PENALTY_MS
        state = s.copy(
            selected = null, mistakes = s.mistakes + 1, streak = 0,
            remainingMs = left.coerceAtLeast(0), phase = if (left <= 0) Phase.OVER else s.phase,
        )
        return TapResult.MISS
    }

    /**
     * Every free row is filled at once from the round's set (after a match, once [REFILL_AT] rows are free).
     * Translations go into the free rows so that, where possible, none lands in its word's row
     * (it would be matched without reading).
     */
    private fun refill(s: PairsState, fresh: Boolean): PairsState {
        val freeLeft = s.left.indices.filter { s.left[it] == null }
        if (freeLeft.isEmpty() || queue.isEmpty()) return s
        val board = s.left.filterNotNull().map { it.card }.toMutableList()
        val added = ArrayList<PairItem>()
        for (i in freeLeft) {
            val w = draw(board) ?: break
            board += w
            added += PairItem(nextId++, w, w.word, PairsDeck.shortRu(w.ru), fresh)
        }
        val left = s.left.toMutableList()
        val right = s.right.toMutableList()
        freeLeft.zip(added).forEach { (i, p) -> left[i] = p }
        val freeRight = rowsFor(right.indices.filter { right[it] == null }.take(added.size), added.map { left.indexOf(it) })
        freeRight.zip(added).forEach { (i, p) -> right[i] = p }
        return s.copy(left = left, right = right)
    }

    /** The next word of the round; a third hard word waits while two are on the board, if anything else is left. */
    private fun draw(board: List<SavedWord>): SavedWord? {
        if (queue.isEmpty()) return null
        val i = queue.indexOfFirst { PairsDeck.hardFits(it, board) }.takeIf { it >= 0 } ?: 0
        return queue.removeAt(i)
    }

    private fun rowsFor(free: List<Int>, rows: List<Int>): List<Int> {
        var best = free.shuffled(rnd)
        repeat(SHUFFLES) {
            if (best.indices.none { best[it] == rows[it] }) return best
            val next = free.shuffled(rnd)
            if (next.indices.count { next[it] == rows[it] } < best.indices.count { best[it] == rows[it] }) best = next
        }
        return best
    }

    companion object {
        const val MISS_PENALTY_MS = 3_000L
        const val STREAK = 5
        const val STREAK_BONUS_MS = 2_000L
        const val POINTS_PER_PAIR = 10
        /** A match is replaced once this many rows are free (or the round has fewer words left). */
        const val REFILL_AT = 2
        private const val SHUFFLES = 20

        fun create(
            words: List<SavedWord>,
            mode: PairsMode,
            now: Long = System.currentTimeMillis(),
            recent: Map<String, Long> = emptyMap(),
            rnd: Random = Random.Default,
        ) = PairsGame(PairsDeck.rounds(words, now, recent, rnd), mode, rnd)
    }
}

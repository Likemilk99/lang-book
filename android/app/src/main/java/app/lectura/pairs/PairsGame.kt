package app.lectura.pairs

import app.lectura.data.MAX_STAGE
import app.lectura.data.Memory
import app.lectura.data.SavedWord
import app.lectura.review.TextMatch
import kotlin.random.Random

/**
 * «Пары на время»: Spanish words on the left, their Russian translations on the right, match as many as you can
 * before the time runs out. Recognition at speed, a warm-up; it never moves the review schedule
 * (docs/pairs-game.md). The web version has the same rules in web/src/lib/pairs.ts.
 */
enum class PairsMode(val key: String, val label: String, val seconds: Int, val startRows: Int, val maxRows: Int) {
    /** Spanish text — Russian text. */
    TEXT("text", "Слово — перевод", 90, 5, 7),

    /** Spanish by ear (a speaker button, no text) — Russian text. */
    AUDIO("audio", "На слух", 120, 4, 6),
    ;

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key } ?: TEXT
    }
}

enum class Side { ES, RU }

data class PairItem(val id: Int, val card: SavedWord, val es: String, val ru: String)

data class Pick(val side: Side, val index: Int)

data class PairsState(
    val left: List<PairItem?>,
    val right: List<PairItem?>,
    val selected: Pick? = null,
    val remainingMs: Long,
    val matched: Int = 0,
    val mistakes: Int = 0,
    val streak: Int = 0,
    /** The pair matched last — shown under the board with the full translation. */
    val last: PairItem? = null,
    val over: Boolean = false,
)

enum class TapResult { NONE, SELECT, MATCH, MISS }

/** Which saved words a game takes, and how a board avoids pairs that can't be told apart. */
object PairsDeck {
    const val SIZE = 60
    const val MIN_WORDS = 8
    private const val MAX_ES_LENGTH = 24
    private const val MAX_HARD_ON_BOARD = 2

    /** Words only (phrases don't fit a button), with a translation, short enough. */
    fun eligible(cards: List<SavedWord>): List<SavedWord> = cards.filter {
        !it.isPhrase && it.ru.isNotBlank() && it.word.isNotBlank() && it.word.length <= MAX_ES_LENGTH
    }

    /**
     * ~50 % fading and hard ones (as extra practice ranks them), ~30 % stages 1–4 due soonest,
     * the rest any other (strong ones keep the pace). Shuffled.
     */
    fun pick(cards: List<SavedWord>, now: Long, rnd: Random = Random.Default, size: Int = SIZE): List<SavedWord> {
        val all = eligible(cards)
        if (all.size <= size) return all.shuffled(rnd)
        val weakN = size / 2
        val midN = size * 3 / 10
        val weak = all.sortedByDescending { weakness(it, now) + rnd.nextDouble(0.0, 0.15) }.take(weakN)
        val taken = weak.mapTo(HashSet()) { it.key }
        val mid = all.filter { it.key !in taken && it.stage in 1..4 }.sortedBy { it.due }.take(midN)
        mid.forEach { taken += it.key }
        val rest = all.filter { it.key !in taken }.shuffled(rnd).take(size - weak.size - mid.size)
        return (weak + mid + rest).shuffled(rnd)
    }

    private fun weakness(w: SavedWord, now: Long): Double =
        (1 - Memory.recall(w, now)) + 0.15 * w.lapses.coerceAtMost(5) + 0.1 * (MAX_STAGE - w.stage) / MAX_STAGE

    /** A word that keeps failing: at most [MAX_HARD_ON_BOARD] of them on a board, or the game stops being fun. */
    fun isHard(w: SavedWord): Boolean = w.lapses >= 5 || (w.stage == 0 && w.lapses >= 3)

    /** The first meaning, to fit a button: «заканчиваться, кончаться» → «заканчиваться». */
    fun shortRu(ru: String): String = ru.split(SEPARATORS).map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ru.trim()

    /** All meanings of a translation, normalized: «звонить, звать» → [звонить, звать]; «(с)делать» → [сделать]. */
    fun meaningsOf(ru: String): List<String> =
        ru.split(SEPARATORS).map { TextMatch.loose(it.replace(PARENS, "")) }.filter { it.isNotBlank() }

    /** Two cards can't share a board when a translation or the Spanish could belong to both (ser/estar → «быть»). */
    fun conflict(a: SavedWord, b: SavedWord): Boolean {
        if (TextMatch.loose(a.word) == TextMatch.loose(b.word)) return true
        val ma = meaningsOf(a.ru).toSet()
        return meaningsOf(b.ru).any { it in ma } || TextMatch.loose(shortRu(a.ru)) == TextMatch.loose(shortRu(b.ru))
    }

    fun fits(w: SavedWord, board: List<SavedWord>): Boolean =
        board.none { it.key == w.key || conflict(it, w) } &&
            (!isHard(w) || board.count(::isHard) < MAX_HARD_ON_BOARD)

    private val SEPARATORS = Regex("[,;/]")
    private val PARENS = Regex("[()]")
}

/** One game. Pure logic: time comes in through [tick], so tests drive it. */
class PairsGame(
    words: List<SavedWord>,
    val mode: PairsMode,
    now: Long = System.currentTimeMillis(),
    private val rnd: Random = Random.Default,
) {
    private val source = PairsDeck.pick(words, now, rnd)
    private val deck = ArrayDeque(source)
    private var nextId = 0

    /** Words missed in this game, by card key (the item tapped first is the one that was being looked for). */
    val missed = LinkedHashMap<String, PairItem>()

    var state: PairsState
        private set

    init {
        val empty = List<PairItem?>(mode.startRows) { null }
        state = PairsState(left = empty, right = empty, remainingMs = mode.seconds * 1000L)
        state = refill(state, force = true)
    }

    fun tick(elapsedMs: Long) {
        if (state.over || elapsedMs <= 0) return
        val left = state.remainingMs - elapsedMs
        state = if (left <= 0) state.copy(remainingMs = 0, over = true, selected = null) else state.copy(remainingMs = left)
    }

    /** Ends the game now (back pressed). */
    fun finish() {
        state = state.copy(over = true, selected = null)
    }

    fun tap(side: Side, index: Int): TapResult {
        val s = state
        if (s.over) return TapResult.NONE
        val column = if (side == Side.ES) s.left else s.right
        val item = column.getOrNull(index) ?: return TapResult.NONE
        val sel = s.selected
        if (sel == null || sel.side == side) {
            state = s.copy(selected = if (sel == Pick(side, index)) null else Pick(side, index))
            return TapResult.SELECT
        }
        val first = (if (sel.side == Side.ES) s.left else s.right)[sel.index] ?: return TapResult.NONE
        if (first.id == item.id) {
            val matched = s.matched + 1
            val streak = s.streak + 1
            val bonus = if (streak % STREAK == 0) STREAK_BONUS_MS else 0
            val rows = (mode.startRows + matched / GROW_EVERY).coerceAtMost(mode.maxRows)
            fun List<PairItem?>.cleared() = map { if (it?.id == item.id) null else it } + List(rows - size) { null }
            state = refill(
                s.copy(
                    left = s.left.cleared(), right = s.right.cleared(), selected = null,
                    matched = matched, streak = streak, last = item, remainingMs = s.remainingMs + bonus,
                ),
            )
            return TapResult.MATCH
        }
        missed.getOrPut(first.card.key) { first }
        val left = s.remainingMs - MISS_PENALTY_MS
        state = s.copy(
            selected = null, mistakes = s.mistakes + 1, streak = 0,
            remainingMs = left.coerceAtLeast(0), over = left <= 0,
        )
        return TapResult.MISS
    }

    /**
     * New pairs go into free rows once two are free (or the board is nearly empty): then a new pair
     * isn't simply «the one in the rows that just cleared». Spanish keeps the row order, Russian is shuffled.
     */
    private fun refill(s: PairsState, force: Boolean = false): PairsState {
        val freeLeft = s.left.indices.filter { s.left[it] == null }
        val onBoard = s.left.filterNotNull()
        if (freeLeft.isEmpty() || (!force && freeLeft.size < 2 && onBoard.size > 2)) return s
        val board = onBoard.map { it.card }.toMutableList()
        val fresh = ArrayList<PairItem>()
        repeat(freeLeft.size) {
            val w = draw(board) ?: return@repeat
            board += w
            fresh += PairItem(nextId++, w, w.word, PairsDeck.shortRu(w.ru))
        }
        val left = s.left.toMutableList()
        val right = s.right.toMutableList()
        freeLeft.zip(fresh).forEach { (i, p) -> left[i] = p }
        val freeRight = rowsFor(right.indices.filter { right[it] == null }.take(fresh.size), fresh.map { left.indexOf(it) })
        freeRight.zip(fresh).forEach { (i, p) -> right[i] = p }
        return s.copy(left = left, right = right, over = s.over || left.all { it == null })
    }

    /**
     * Places the translations in [free] rows so that as few as possible land in their word's row ([rows]):
     * a translation right next to its word is matched without reading.
     */
    private fun rowsFor(free: List<Int>, rows: List<Int>): List<Int> {
        var best = free.shuffled(rnd)
        repeat(SHUFFLES) {
            if (best.indices.none { best[it] == rows[it] }) return best
            val next = free.shuffled(rnd)
            if (next.indices.count { next[it] == rows[it] } < best.indices.count { best[it] == rows[it] }) best = next
        }
        return best
    }

    /** The next word that can share the board; the deck starts over when it runs out. */
    private fun draw(board: List<SavedWord>): SavedWord? {
        if (deck.isEmpty()) deck.addAll(source.shuffled(rnd))
        val i = deck.indexOfFirst { PairsDeck.fits(it, board) }
        if (i >= 0) return deck.removeAt(i)
        // Everything left in the deck clashes with the board: look in the whole source once more.
        return source.shuffled(rnd).firstOrNull { PairsDeck.fits(it, board) }
    }

    companion object {
        const val MISS_PENALTY_MS = 3_000L
        const val STREAK = 5
        const val STREAK_BONUS_MS = 2_000L
        const val GROW_EVERY = 10
        private const val SHUFFLES = 20
    }
}

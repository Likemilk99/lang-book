package app.lectura

import app.lectura.data.SavedWord
import app.lectura.pairs.PairsDeck
import app.lectura.pairs.PairsGame
import app.lectura.pairs.PairsMode
import app.lectura.pairs.Phase
import app.lectura.pairs.Side
import app.lectura.pairs.TapResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PairsGameTest {
    private var nextId = 0L
    private fun w(es: String, ru: String, stage: Int = 2, lapses: Int = 0, phrase: Boolean = false) = SavedWord(
        id = ++nextId, key = es, word = es, lemma = es, ru = ru, grammar = "", sentence = "", sentenceRu = "",
        bookId = "", createdAt = 0, due = 0, stage = stage, lapses = lapses,
        kind = if (phrase) SavedWord.KIND_PHRASE else SavedWord.KIND_WORD,
    )

    private val words = (1..60).map { w("es$it", "ru$it") }
    private val total = PairsDeck.ROUND_SIZES.sum()

    private fun game(cards: List<SavedWord> = words, mode: PairsMode = PairsMode.TEXT, seed: Int = 1) =
        PairsGame.create(cards, mode, now = 0, rnd = Random(seed))

    /** Matches the first pair on the board. */
    private fun PairsGame.matchOne(): TapResult {
        val s = state
        val i = s.left.indexOfFirst { it != null }
        val id = s.left[i]!!.id
        tap(Side.ES, i)
        return tap(Side.RU, s.right.indexOfFirst { it?.id == id })
    }

    @Test
    fun deckTakesWordsOnly() {
        val cards = listOf(w("perro", "собака"), w("¿Qué tal?", "как дела?", phrase = true), w("gato", ""))
        assertEquals(listOf("perro"), PairsDeck.eligible(cards).map { it.key })
    }

    @Test
    fun threeRoundsOfTheirOwnWords() {
        val rounds = PairsDeck.rounds(words, now = 0, rnd = Random(1))
        assertEquals(PairsDeck.ROUND_SIZES, rounds.map { it.size })
        val keys = rounds.flatten().map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun fadingWordsFirstAndSpreadOverRounds() {
        val weak = (1..40).map { w("weak$it", "слабое$it", stage = 0, lapses = 2) }
        val strong = (1..100).map { w("strong$it", "сильное$it", stage = 6) }
        val rounds = PairsDeck.rounds(weak + strong, now = 0, rnd = Random(1))
        assertTrue(rounds.flatten().count { it.key.startsWith("weak") } >= total / 2)
        rounds.forEach { r -> assertTrue(r.any { it.key.startsWith("weak") }) }
    }

    @Test
    fun recentlyMatchedWordsWait() {
        val recent = words.take(40).associate { it.key to 0L }
        val keys = PairsDeck.rounds(words, now = 1000, recent = recent, rnd = Random(2)).flatten().map { it.key }
        // The 20 not recent ones come first, the rest is filled from the recent ones.
        assertTrue(words.drop(40).all { it.key in keys })
        assertEquals(total, keys.size)
    }

    @Test
    fun shortTranslationIsTheFirstMeaning() {
        assertEquals("заканчиваться", PairsDeck.shortRu("заканчиваться, кончаться"))
        assertEquals("быть", PairsDeck.shortRu("быть"))
    }

    @Test
    fun overlappingTranslationsNeverShareARound() {
        val ser = w("ser", "быть")
        val estar = w("estar", "быть, находиться")
        val llamar = w("llamar", "звонить, звать")
        val gritar = w("gritar", "кричать, звать")
        assertTrue(PairsDeck.conflict(ser, estar))
        assertTrue(PairsDeck.conflict(llamar, gritar))
        assertFalse(PairsDeck.conflict(ser, llamar))
        for (seed in 1..10) {
            PairsDeck.rounds(listOf(ser, estar, llamar, gritar) + words.take(10), now = 0, rnd = Random(seed)).forEach { r ->
                val k = r.map { it.key }
                assertFalse("ser" in k && "estar" in k)
                assertFalse("llamar" in k && "gritar" in k)
            }
        }
    }

    @Test
    fun atMostTwoHardWordsOnABoard() {
        val hard = (1..10).map { w("hard$it", "трудное$it", stage = 0, lapses = 9) }
        val g = game(hard + words, seed = 5)
        assertTrue(g.state.left.filterNotNull().count { PairsDeck.isHard(it.card) } <= 2)
    }

    @Test
    fun matchesAreReplacedTwoAtATimeAndTheBoardKeepsItsSize() {
        val g = game(seed = 7)
        val s = g.state
        assertEquals(PairsDeck.ROWS, s.left.size)
        assertTrue(s.left.all { it != null && !it.fresh })
        assertEquals(TapResult.MATCH, g.matchOne())
        // One free row waits for the next match.
        assertEquals(1, g.state.left.count { it == null })
        assertEquals(1, g.state.right.count { it == null })
        assertEquals(TapResult.MATCH, g.matchOne())
        val after = g.state
        assertEquals(PairsDeck.ROWS, after.left.size)
        assertTrue(after.left.all { it != null })
        assertTrue(after.right.all { it != null })
        assertEquals(PairsGame.REFILL_AT, after.left.count { it!!.fresh })
        assertEquals(after.left.map { it!!.id }.toSet(), after.right.map { it!!.id }.toSet())
    }

    @Test
    fun theLastWordOfARoundComesInAlone() {
        // 8 words: 5 on the board, 3 in the queue — two come in after the second match, the last one after the third.
        val g = game(seed = 8)
        repeat(2) { g.matchOne() }
        assertEquals(TapResult.MATCH, g.matchOne())
        assertTrue(g.state.left.all { it != null })
    }

    @Test
    fun aTranslationIsNeverInItsWordsRowOnAFreshBoard() {
        for (seed in 1..30) {
            val s = game(seed = seed).state
            s.left.forEachIndexed { i, p -> assertTrue(s.right[i]?.id != p!!.id) }
        }
    }

    @Test
    fun missCostsTimeAndIsCountedForTheFirstTap() {
        val g = game(seed = 3)
        val s = g.state
        val item = s.left[0]!!
        val wrong = s.right.indexOfFirst { it != null && it.id != item.id }
        g.tap(Side.ES, 0)
        assertEquals(TapResult.MISS, g.tap(Side.RU, wrong))
        assertEquals(1, g.state.mistakes)
        assertEquals(s.roundMs - PairsGame.MISS_PENALTY_MS, g.state.remainingMs)
        assertEquals(listOf(item.card.key), g.missed.keys.toList())
    }

    @Test
    fun sameSideTapsMoveTheSelection() {
        val g = game(seed = 2)
        g.tap(Side.ES, 0)
        g.tap(Side.ES, 2)
        assertEquals(2, g.state.selected?.index)
        g.tap(Side.ES, 2)
        assertNull(g.state.selected)
    }

    @Test
    fun roundsBreakBetweenAndScore() {
        val g = game(seed = 4)
        val sizes = PairsDeck.ROUND_SIZES
        repeat(sizes[0]) { g.matchOne() }
        val s = g.state
        assertEquals(Phase.BREAK, s.phase)
        assertEquals(sizes[0] * PairsGame.POINTS_PER_PAIR + s.roundBonus, s.points)
        // The clock stands in a break.
        g.tick(10_000)
        assertEquals(s.remainingMs, g.state.remainingMs)
        assertEquals(TapResult.NONE, g.tap(Side.ES, 0))

        g.nextRound()
        assertEquals(1, g.state.round)
        assertEquals(Phase.PLAYING, g.state.phase)
        assertEquals(sizes[1], g.state.roundSize)
        assertEquals(PairsMode.TEXT.roundSeconds[1] * 1000L, g.state.remainingMs)
        repeat(sizes[1]) { g.matchOne() }
        g.nextRound()
        repeat(sizes[2]) { g.matchOne() }
        assertEquals(Phase.OVER, g.state.phase)
        assertTrue(g.state.won)
        assertEquals(sizes.sum(), g.matchedKeys.size)
    }

    @Test
    fun theBoardEmptiesAtTheEndOfARound() {
        val g = game(seed = 6)
        repeat(PairsDeck.ROUND_SIZES[0] - 2) { g.matchOne() }
        assertEquals(2, g.state.left.count { it != null })
        assertEquals(2, g.state.right.count { it != null })
    }

    @Test
    fun streakBonus() {
        val g = game(seed = 4)
        val start = g.state.remainingMs
        repeat(PairsGame.STREAK) { g.matchOne() }
        assertEquals(start + PairsGame.STREAK_BONUS_MS, g.state.remainingMs)
    }

    @Test
    fun timeRunsOut() {
        val g = game(mode = PairsMode.AUDIO)
        g.tick(PairsMode.AUDIO.roundSeconds[0] * 1000L - 1)
        assertFalse(g.state.over)
        g.tick(5)
        assertTrue(g.state.over)
        assertFalse(g.state.won)
        assertEquals(TapResult.NONE, g.tap(Side.ES, 0))
    }

    @Test
    fun fewWordsMakeFewerRounds() {
        val g = game(words.take(10))
        assertEquals(2, g.state.rounds)
        assertEquals(8, g.state.roundSize)
        assertEquals(2, g.roundSize(1))
    }
}

package app.lectura

import app.lectura.data.SavedWord
import app.lectura.pairs.PairsDeck
import app.lectura.pairs.PairsGame
import app.lectura.pairs.PairsMode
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

    private val words = (1..20).map { w("es$it", "ru$it") }

    @Test
    fun deckTakesWordsOnly() {
        val cards = listOf(w("perro", "собака"), w("¿Qué tal?", "как дела?", phrase = true), w("gato", ""))
        assertEquals(listOf("perro"), PairsDeck.eligible(cards).map { it.key })
    }

    @Test
    fun deckPrefersFadingWords() {
        val weak = (1..40).map { w("weak$it", "слабое$it", stage = 0, lapses = 5) }
        val strong = (1..100).map { w("strong$it", "сильное$it", stage = 6) }
        val deck = PairsDeck.pick(weak + strong, now = 0, rnd = Random(1))
        assertEquals(PairsDeck.SIZE, deck.size)
        // Half the deck is the most fading ones; the random rest can add a few more.
        assertTrue(deck.count { it.key.startsWith("weak") } >= PairsDeck.SIZE / 2)
    }

    @Test
    fun shortTranslationIsTheFirstMeaning() {
        assertEquals("заканчиваться", PairsDeck.shortRu("заканчиваться, кончаться"))
        assertEquals("быть", PairsDeck.shortRu("быть"))
    }

    @Test
    fun overlappingTranslationsNeverShareABoard() {
        val ser = w("ser", "быть")
        val estar = w("estar", "быть, находиться")
        val llamar = w("llamar", "звонить, звать")
        val gritar = w("gritar", "кричать, звать")
        assertTrue(PairsDeck.conflict(ser, estar))
        assertTrue(PairsDeck.conflict(llamar, gritar))
        assertFalse(PairsDeck.conflict(ser, llamar))
        val game = PairsGame(listOf(ser, estar, llamar, gritar) + words, PairsMode.TEXT, rnd = Random(3))
        val board = game.state.left.filterNotNull().map { it.card.key }
        assertFalse("ser" in board && "estar" in board)
        assertFalse("llamar" in board && "gritar" in board)
    }

    @Test
    fun atMostTwoHardWordsOnABoard() {
        val hard = (1..10).map { w("hard$it", "трудное$it", stage = 0, lapses = 9) }
        val game = PairsGame(hard + words, PairsMode.TEXT, rnd = Random(5))
        assertTrue(game.state.left.filterNotNull().count { PairsDeck.isHard(it.card) } <= 2)
    }

    @Test
    fun matchMissAndRefill() {
        val game = PairsGame(words, PairsMode.TEXT, rnd = Random(7))
        val s = game.state
        assertEquals(5, s.left.size)
        val item = s.left[0]!!
        val ruIndex = s.right.indexOfFirst { it?.id == item.id }
        val wrongIndex = s.right.indexOfFirst { it != null && it.id != item.id }

        assertEquals(TapResult.SELECT, game.tap(Side.ES, 0))
        assertEquals(TapResult.MISS, game.tap(Side.RU, wrongIndex))
        assertEquals(1, game.state.mistakes)
        assertEquals(PairsMode.TEXT.seconds * 1000L - PairsGame.MISS_PENALTY_MS, game.state.remainingMs)
        assertEquals(listOf(item.card.key), game.missed.keys.toList())

        // The other side first works too.
        assertEquals(TapResult.SELECT, game.tap(Side.RU, ruIndex))
        assertEquals(TapResult.MATCH, game.tap(Side.ES, 0))
        assertEquals(1, game.state.matched)
        assertEquals(item, game.state.last)
        // One free row waits for a second one.
        assertNull(game.state.left[0])

        val next = game.state.left[1]!!
        game.tap(Side.ES, 1)
        game.tap(Side.RU, game.state.right.indexOfFirst { it?.id == next.id })
        assertEquals(2, game.state.matched)
        assertTrue(game.state.left.all { it != null })
        assertTrue(game.state.right.all { it != null })
        assertEquals(game.state.left.map { it!!.id }.toSet(), game.state.right.map { it!!.id }.toSet())
    }

    @Test
    fun aTranslationIsNeverInItsWordsRowOnAFreshBoard() {
        for (seed in 1..30) {
            val s = PairsGame(words, PairsMode.TEXT, rnd = Random(seed)).state
            s.left.forEachIndexed { i, p -> assertTrue(s.right[i]?.id != p!!.id) }
        }
    }

    @Test
    fun sameSideTapsMoveTheSelection() {
        val game = PairsGame(words, PairsMode.TEXT, rnd = Random(2))
        game.tap(Side.ES, 0)
        game.tap(Side.ES, 2)
        assertEquals(2, game.state.selected?.index)
        game.tap(Side.ES, 2)
        assertNull(game.state.selected)
    }

    @Test
    fun streakBonusAndGrowingBoard() {
        val game = PairsGame(words, PairsMode.TEXT, rnd = Random(4))
        repeat(PairsGame.GROW_EVERY) {
            val s = game.state
            val i = s.left.indexOfFirst { it != null }
            val id = s.left[i]!!.id
            game.tap(Side.ES, i)
            game.tap(Side.RU, s.right.indexOfFirst { it?.id == id })
        }
        val bonus = PairsGame.STREAK_BONUS_MS * (PairsGame.GROW_EVERY / PairsGame.STREAK)
        assertEquals(PairsMode.TEXT.seconds * 1000L + bonus, game.state.remainingMs)
        assertEquals(PairsMode.TEXT.startRows + 1, game.state.left.size)
    }

    @Test
    fun timeRunsOut() {
        val game = PairsGame(words, PairsMode.AUDIO, rnd = Random(1))
        assertEquals(4, game.state.left.size)
        game.tick(PairsMode.AUDIO.seconds * 1000L - 1)
        assertFalse(game.state.over)
        game.tick(5)
        assertTrue(game.state.over)
        assertEquals(TapResult.NONE, game.tap(Side.ES, 0))
    }
}

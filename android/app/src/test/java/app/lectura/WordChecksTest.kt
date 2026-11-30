package app.lectura

import app.lectura.data.SavedWord
import app.lectura.data.WordCheck
import app.lectura.data.WordChecks
import app.lectura.review.CheckView
import app.lectura.review.checkView
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class WordChecksTest {
    private val card = SavedWord(
        key = "tiempo", word = "tiempo", lemma = "tiempo", ru = "погода", grammar = "", sentence = "Hace buen tiempo.",
        sentenceRu = "Хорошая погода.", bookId = "b", createdAt = 0, due = 0,
    )

    private fun check(status: String, sent: String = "погода", old: String = "", new: String = "") =
        WordCheck(key = "tiempo", sentRu = sent, status = status, oldRu = old, newRu = new, requestedAt = 1)

    @Test
    fun iconStates() {
        assertEquals(CheckView.IDLE, checkView(card, null, inFlight = false, macOnline = true))
        assertEquals(CheckView.WAITING, checkView(card, check(WordCheck.PENDING), inFlight = false, macOnline = false))
        assertEquals(CheckView.CHECKING, checkView(card, check(WordCheck.PENDING), inFlight = true, macOnline = false))
        assertEquals(CheckView.CHECKING, checkView(card, check(WordCheck.PENDING), inFlight = false, macOnline = true))
        assertEquals(CheckView.OK, checkView(card, check(WordCheck.OK, new = "погода"), false, false))
        val fixedCard = card.copy(ru = "время; погода")
        val fixed = check(WordCheck.FIXED, old = "погода", new = "время; погода")
        assertEquals(CheckView.FIXED, checkView(fixedCard, fixed, false, false))
        assertEquals(CheckView.REVERTED, checkView(card, fixed.copy(status = WordCheck.REVERTED), false, false))
        assertEquals(CheckView.ERROR, checkView(card, check(WordCheck.ERROR), false, false))
    }

    @Test
    fun finishedCheckOfAnotherTranslationAllowsANewOne() {
        // The dictionary changed the card after the check: the old answer is not about this translation.
        val other = card.copy(ru = "время")
        assertEquals(CheckView.IDLE, checkView(other, check(WordCheck.OK, new = "погода"), false, false))
        assertEquals(CheckView.IDLE, checkView(other, check(WordCheck.FIXED, old = "x", new = "погода"), false, false))
    }

    @Test
    fun requestMatchesServerContract() {
        // pipeline/wordcheck.py clean_item reads these keys.
        val item = WordChecks.CheckItem.of(card)
        val json = Json.encodeToString(WordChecks.CheckItem.serializer(), item)
        for (k in listOf("key", "word", "lemma", "ru", "kind", "grammar", "examples", "es")) {
            assert("\"$k\"" in json) { "missing $k in $json" }
        }
        assertEquals(listOf("Hace buen tiempo."), item.examples.map { it.es })
        // The server's answer (WS check.done carries "type" too).
        val r = Json { ignoreUnknownKeys = true }.decodeFromString(
            WordChecks.CheckResult.serializer(),
            """{"type":"check.done","key":"tiempo","ru":"погода","verdict":"incomplete","newRu":"время; погода","note":"…"}""",
        )
        assertEquals("время; погода", r.newRu)
    }
}

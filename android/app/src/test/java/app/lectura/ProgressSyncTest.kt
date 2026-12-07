package app.lectura

import app.lectura.data.SavedWord
import app.lectura.data.Srs
import app.lectura.data.StudyKind
import app.lectura.data.WebOp
import app.lectura.data.dayOf
import app.lectura.data.grammarSessionResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Calendar

/** The contract with pipeline/userstate.py: op kinds and fields, as the server hands them to the phone. */
class ProgressSyncTest {
    private val json = Json { ignoreUnknownKeys = true }

    /** /state/pull output of userstate.clean_op for every kind (made by the server code, see docs/progress-sync.md). */
    private val pulled = """{"ops": [{"id": 1, "kind": "review", "at": 1795900000000, "key": "hablar", "grade": 2, "stage": 1}, {"id": 2, "kind": "practice", "at": 1795900000000, "key": "mano", "correct": false}, {"id": 3, "kind": "free", "at": 1795900000000, "correct": true}, {"id": 4, "kind": "speaking", "at": 1795900000000}, {"id": 5, "kind": "read", "at": 1795900000000, "n": 3}, {"id": 6, "kind": "progress", "at": 1795900000000, "book": "a1-13-el-bar-de-manolo", "chapter": 2, "sentence": 5}, {"id": 7, "kind": "save_word", "at": 1795900000000, "card": {"key": "Mano", "word": "mano", "lemma": "", "ru": "рука", "grammar": "", "sentence": "", "sentenceRu": "", "bookId": "", "examples": [{"form": "manos", "sentence": "Las manos.", "sentenceRu": "Руки.", "ru": "", "g": "", "bookId": "", "createdAt": 0}]}, "known": true}, {"id": 8, "kind": "add_phrases", "at": 1795900000000, "phrases": [{"id": "", "es": "Vale, gracias.", "ru": "Хорошо, спасибо."}], "label": "разговор: Бар"}, {"id": 9, "kind": "delete_word", "at": 1795900000000, "key": "perro"}, {"id": 10, "kind": "grammar", "at": 1795900000000, "topic": "a1-ser-estar", "level": "A1", "right": 8, "total": 10, "shown": ["a1-ser-estar#3", "a1-ser-estar#7"]}, {"id": 11, "kind": "time", "at": 1795900000000, "study": "reading", "ms": 90000}], "last": 11}"""

    @Test
    fun kindsMatchServer() {
        val py = File("../../pipeline/userstate.py").readText()
        val line = py.lines().first { it.startsWith("KINDS = (") }
        assertEquals(WebOp.KINDS, Regex("\"([a-z_]+)\"").findAll(line).map { it.groupValues[1] }.toList())
    }

    @Test
    fun studyKindsMatchServer() {
        val py = File("../../pipeline/userstate.py").readText()
        val line = py.lines().first { it.startsWith("STUDY_KINDS = (") }
        assertEquals(StudyKind.entries.map { it.key }, Regex("\"([a-z_]+)\"").findAll(line).map { it.groupValues[1] }.toList())
    }

    @Test
    fun parsesEveryKindTheServerSends() {
        val ops = json.parseToJsonElement(pulled).jsonObject["ops"]!!.jsonArray.map { json.decodeFromJsonElement(WebOp.serializer(), it) }
        assertEquals(WebOp.KINDS, ops.map { it.kind })
        val byKind = ops.associateBy { it.kind }
        byKind.getValue("review").let { assertEquals("hablar", it.key); assertEquals(2, it.grade); assertEquals(1, it.stage) }
        assertEquals(false, byKind.getValue("practice").correct)
        assertEquals(3, byKind.getValue("read").n)
        byKind.getValue("progress").let { assertEquals("a1-13-el-bar-de-manolo", it.book); assertEquals(2, it.chapter); assertEquals(5, it.sentence) }
        val save = byKind.getValue("save_word")
        assertTrue(save.known)
        val card = save.card!!.toSavedWord(save.at)
        assertEquals("mano", card.key) // the key is normalized like wordKey
        assertEquals("manos", card.examples.single().form)
        assertEquals(save.at, card.createdAt)
        assertEquals(save.at, card.due)
        byKind.getValue("add_phrases").let { assertEquals("Vale, gracias.", it.phrases.single().es); assertEquals("разговор: Бар", it.label) }
        assertEquals("perro", byKind.getValue("delete_word").key)
        byKind.getValue("grammar").let {
            assertEquals("a1-ser-estar", it.topic); assertEquals("A1", it.level)
            assertEquals(8, it.right); assertEquals(10, it.total)
            assertEquals(listOf("a1-ser-estar#3", "a1-ser-estar#7"), it.shown)
        }
        byKind.getValue("time").let { assertEquals("reading", it.study); assertEquals(90_000L, it.ms) }
    }

    /** A web grammar session applied later is scheduled from its own time (web/src/lib/grammar.test.ts has the same cases). */
    @Test
    fun grammarSessionKeepsItsTime() {
        val at = 1_795_900_000_000L
        val day = 86_400_000L
        val first = grammarSessionResult(null, "t", "A1", 8, 10, listOf("t#1", "t#2"), at)
        assertEquals(1, first.stage); assertEquals(1, first.intervalDays); assertEquals(at + day, first.due)
        assertEquals(at, first.lastPracticed); assertEquals(80, first.lastPct); assertEquals("t#1,t#2", first.recentIds)
        val second = grammarSessionResult(first, "t", "A1", 10, 10, listOf("t#3", "t#1"), at + day)
        assertEquals(2, second.stage); assertEquals(3, second.intervalDays); assertEquals(at + 4 * day, second.due)
        assertEquals("t#3,t#1,t#2", second.recentIds); assertEquals(2, second.sessions); assertEquals(18, second.correct)
        val middle = grammarSessionResult(second, "t", "A1", 6, 10, emptyList(), at + 4 * day)
        assertEquals(2, middle.stage); assertEquals(3, middle.intervalDays); assertEquals(100, middle.bestPct)
        val bad = grammarSessionResult(middle, "t", "A1", 5, 10, emptyList(), at + 5 * day)
        assertEquals(1, bad.stage); assertEquals(0, bad.intervalDays); assertEquals(at + 5 * day, bad.due)
        val fromZero = grammarSessionResult(null, "t", "A2", 1, 10, emptyList(), at)
        assertEquals(0, fromZero.stage); assertEquals(0, fromZero.intervalDays)
    }

    /** A web answer applied a day later is scheduled from its own time and counted on its own day. */
    @Test
    fun answerKeepsItsTime() {
        val cal = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 28, 22, 30) }
        val yesterday = cal.timeInMillis
        assertEquals("2026-11-28", dayOf(yesterday))
        val w = SavedWord(key = "hola", word = "hola", lemma = "hola", ru = "привет", grammar = "", sentence = "", sentenceRu = "",
            bookId = "", createdAt = 0, due = 0)
        val s = Srs.schedule(w, Srs.GOOD, yesterday)
        assertEquals(yesterday + 86_400_000L, s.due)
    }
}

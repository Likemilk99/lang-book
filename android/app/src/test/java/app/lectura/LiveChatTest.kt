package app.lectura

import app.lectura.data.ChatState
import app.lectura.data.LiveChat
import app.lectura.model.AskAnswer
import app.lectura.model.CHAT_LEVELS
import app.lectura.model.CHAT_TOPICS
import app.lectura.model.ChatPair
import app.lectura.model.ChatReply
import app.lectura.model.ChatVoice
import app.lectura.model.spliceDictation
import app.lectura.model.ChatTopic
import app.lectura.model.StoryChains
import app.lectura.model.SuggestedTopics
import app.lectura.model.TopicStat
import app.lectura.model.TopicStats
import app.lectura.model.VocabList
import app.lectura.model.dropNumberGloss
import app.lectura.ui.nextHintLevel
import app.lectura.ui.TopicStatParts
import app.lectura.ui.topicStatParts
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LiveChatTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun topicsAreConsistent() {
        assertEquals(CHAT_TOPICS.size, CHAT_TOPICS.map { it.id }.toSet().size)
        val themes = json.decodeFromString<VocabList>(File("src/main/assets/curriculum/vocab_A1.json").readText())
            .themes.map { it.id }.toSet()
        CHAT_TOPICS.forEach { t ->
            assertTrue(t.id, t.title.isNotBlank() && t.scene.isNotBlank() && t.role.isNotBlank())
            assertTrue(t.id, t.gender == "m" || t.gender == "f")
            assertTrue(t.id, t.goals.isNotEmpty())
            assertEquals(t.id, t.goals.size, t.goals.map { it.id }.toSet().size)
            // Ограничения сервера (pipeline/server.py clean_topic).
            assertTrue(t.id, t.scene.length <= 1500 && t.role.length <= 300 && t.goals.size <= 8)
            t.goals.forEach { g -> assertTrue(g.id, g.id.length <= 40 && g.ru.length <= 200) }
            t.vocab.forEach { v -> assertTrue("${t.id}: $v", v in themes) }
        }
    }

    @Test
    fun idMatchesServer() {
        val re = Regex("^[a-f0-9]{8,32}$") // pipeline/server.py CHAT_ID_RE
        repeat(20) { assertTrue(re.matches(LiveChat.newId())) }
    }

    /** The web version (web/src/lib/topics.json) offers the same scenes: a topic added here must be added there. */
    @Test
    fun webTopicsMatch() {
        val web = json.decodeFromString<List<ChatTopic>>(File("../../web/src/lib/topics.json").readText())
        assertEquals(CHAT_TOPICS, web)
    }

    @Test
    fun levelsMatchServer() {
        val py = File("../../pipeline/chat.py").readText()
        assertTrue(py.contains("LEVELS = (" + CHAT_LEVELS.joinToString(", ") { "\"$it\"" } + ")"))
    }

    @Test
    fun parsesServerReply() {
        val r = json.decodeFromString<ChatReply>(
            """{"chat":"abc","audio":true,"turn":2,"reply":"Vale. ¿Algo más?","sentences":2,"ru":"Хорошо. Что-то ещё?",
               "fix":{"es":"Quería un café.","ru":"вежливее"},"hints":[{"es":"nada más","ru":"больше ничего"}],"chunks":[{"es":"nada más, gracias","ru":"больше ничего, спасибо"}],
               "brief":{"words":[{"es":"tos","ru":"кашель","tag":"review"},{"es":"fiebre"}],"phrases":[{"es":"Me duele…","ru":"У меня болит…"}]},
               "sample":{"es":"No, gracias.","ru":"Нет, спасибо."},"words":[{"es":"doler","form":"duele","ru":"болеть"}],"goals_done":["drink"],"end":false,
               "firstMs":700,"totalMs":2500,"unknown":1}""",
        )
        assertEquals("Quería un café.", r.fix?.es)
        assertEquals(listOf("drink"), r.goals_done)
        assertEquals(2, r.sentences)
        assertEquals("nada más, gracias", r.chunks.single().es)
        assertTrue(json.decodeFromString<ChatReply>("""{"reply":"Hola"}""").chunks.isEmpty())
        assertEquals(listOf("review", ""), r.brief!!.words.map { it.tag })
        assertEquals("Me duele…", r.brief!!.phrases.single().es)
        assertNull(json.decodeFromString<ChatReply>("""{"reply":"Hola"}""").brief)
        assertEquals("duele", r.words.single().form)
        val how = json.decodeFromString<AskAnswer>(
            """{"options":[{"es":"¿Hay descuento?","ru":"Есть скидка?"}],"note_ru":"","example":{"es":"¿Hay descuento para estudiantes?","ru":"…"}}""",
        )
        assertEquals("¿Hay descuento?", how.options.single().es)
        assertNull(how.word)
        val word = json.decodeFromString<AskAnswer>("""{"word":{"es":"doler","ru":"болеть","form_ru":"болит","note_ru":"3 л."}}""")
        assertEquals("болит", word.word?.form_ru)
        val noFix = json.decodeFromString<ChatReply>("""{"reply":"Hola","fix":null}""")
        assertNull(noFix.fix)
    }

    @Test
    fun hintStepsSkipEmpty() {
        val topic = CHAT_TOPICS.first { it.vocab.isNotEmpty() }
        val p = ChatPair("fiebre", "температура")
        val full = ChatState("c", topic, "A1", hints = listOf(p), chunks = listOf(p), sample = p)
        assertEquals(listOf(1, 2, 3, 4, 0), generateSequence(0) { nextHintLevel(full, it) }.drop(1).take(5).toList())
        // Older Mac server: no phrase pieces, so the second tap goes straight to the sample answer.
        val old = full.copy(chunks = emptyList())
        assertEquals(3, nextHintLevel(old, 1))
        assertEquals(0, nextHintLevel(old.copy(sample = null, topic = topic.copy(vocab = emptyList())), 1))
    }

    @Test
    fun numberGlossIsDroppedForSpeechAndReview() {
        assertEquals("Son veinticinco euros", dropNumberGloss("Son veinticinco (25) euros"))
        assertEquals("a las cinco y media", dropNumberGloss("a las cinco y media (5:30)"))
        assertEquals("un euro con ochenta", dropNumberGloss("un euro con ochenta (1,80 €)"))
        // brackets without digits are not a number gloss
        assertEquals("tomar (medicina)", dropNumberGloss("tomar (medicina)"))
    }

    @Test
    fun topicStatLine() {
        val day = 86_400_000L
        val now = 100 * day
        // The UI shows these as «✓ 3 раза · вчера · цели 2/3», «✓ 1 раз · сегодня», «✓ 11 раз · 5 дн. назад».
        assertEquals(TopicStatParts(3, 1, 2, 3), topicStatParts(TopicStat(3, now - day - 1000, 2, 3), now))
        assertEquals(TopicStatParts(1, 0, 0, 0), topicStatParts(TopicStat(1, now - 1000, 0, 0), now))
        assertEquals(TopicStatParts(11, 5, 0, 0), topicStatParts(TopicStat(11, now - 5 * day, 0, 0), now))
        assertEquals(null, topicStatParts(TopicStat(2, 0, 0, 0), now).days)
        val stats = json.decodeFromString<TopicStats>("""{"topics":{"doctor":{"count":2,"last":5,"best":3,"goals":3,"turns":17}}}""")
        assertEquals(17, stats.topics["doctor"]?.turns)
    }

    @Test
    fun parsesSuggestedTopics() {
        val got = json.decodeFromString<SuggestedTopics>(
            """{"topics":[{"id":"s-physio-642f","emoji":"💆","title":"Физиотерапевт","scene":"A physio in Valencia.",
               "role":"Marta","gender":"f","usted":true,"goals":[{"id":"pain","ru":"сказать, что болит"}],
               "vocab":["body-health"],"targets":[{"es":"espalda","ru":"спина"}],"why":"Тренирует me duele."}]}""",
        )
        val t = got.topics.single()
        assertEquals("espalda", t.targets.single().es)
        assertEquals("", t.day)
        // the topic goes back to the Mac whole: targets included
        assertTrue(json.encodeToString(ChatTopic.serializer(), t).contains("\"targets\""))
    }

    @Test
    fun parsesStoryChains() {
        val c = json.decodeFromString<StoryChains>(
            """{"chains":[{"id":"a3ddd294","title":"Рождество в Russafa","emoji":"🎄","premise_ru":"…","current":1,
               "episodes":[{"id":"c-a3ddd294-1","emoji":"📝","title":"Запись на курс","scene":"An adult school.","role":"Carmen",
                 "gender":"f","usted":true,"goals":[{"id":"a","ru":"x"}],"vocab":["education"],"targets":[{"es":"clase","ru":"урок"}],
                 "why":"w","teaser":"t","done":true,"unlocked":true},
                {"id":"c-a3ddd294-2","title":"Первый урок","scene":"The first class.","role":"Lucía","done":false,"unlocked":true}]}]}""",
        ).chains.single()
        assertEquals(false, c.finished)
        val t = c.episodes[1].topic()
        assertEquals("c-a3ddd294-2", t.id)
        assertEquals("Первый урок", t.title)
        assertEquals("The first class.", t.scene)
        assertEquals("Lucía", t.role)
        assertEquals("clase", c.episodes[0].topic().targets.single().es)
        assertTrue(c.copy(current = 2).finished)
    }

    @Test
    fun voiceKeys() {
        ChatVoice.entries.forEach { assertEquals(it, ChatVoice.of(it.key)) }
        assertEquals(ChatVoice.PHONE, ChatVoice.of("???"))
    }

    // The same cases as text.test.ts (spliceDictation).
    @Test
    fun dictationGoesToTheCursor() {
        assertEquals("Quiero un café" to 14, spliceDictation("", "", " Quiero un café ").let { it.text to it.caret })
        assertEquals("Quiero un café con leche", spliceDictation("Quiero un café", "", "con leche").text)
        assertEquals("Quiero un café con leche, por favor", spliceDictation("Quiero un café", ", por favor", "con leche").text)
        val mid = spliceDictation("Quiero ", "café", "un")
        assertEquals("Quiero un café", mid.text)
        assertEquals(9, mid.caret)
        assertEquals("¿Dónde está?", spliceDictation("¿", "?", "Dónde está").text)
        assertEquals("Hola" to 4, spliceDictation("Hola", "", "  ").let { it.text to it.caret })
    }
}

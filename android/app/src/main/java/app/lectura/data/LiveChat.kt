package app.lectura.data

import android.content.Context
import android.util.Log
import app.lectura.R
import app.lectura.model.ABOUT_QUESTIONS
import app.lectura.model.Character
import app.lectura.model.AskAnswer
import app.lectura.model.ChatBrief
import app.lectura.model.ChatWord
import app.lectura.model.WordInfo
import app.lectura.model.dropNumberGloss
import app.lectura.model.ChatPair
import app.lectura.model.ChatReply
import app.lectura.model.ChatTopic
import app.lectura.model.ChatVoice
import app.lectura.model.CHAT_TOPICS
import app.lectura.model.Phrase
import app.lectura.model.NewStoryChain
import app.lectura.model.StoryChain
import app.lectura.model.StoryChains
import app.lectura.model.SuggestedTopics
import app.lectura.model.TopicStat
import app.lectura.model.TopicStats
import app.lectura.playback.ClipPlayer
import app.lectura.speech.SpeechTts
import app.lectura.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.security.SecureRandom

/** Реплика в разговоре. */
data class ChatMsg(
    val key: Int,
    val mine: Boolean,
    val text: String,
    /** Перевод реплики собеседника. */
    val ru: String = "",
    /** Для реплики ученика: как сказать правильно. */
    val fix: ChatPair? = null,
    /** Незнакомые слова из реплики собеседника. */
    val words: List<ChatWord> = emptyList(),
    /** Собеседник ещё «печатает». */
    val pending: Boolean = false,
    /** Не дошло до Mac — можно повторить. */
    val failed: Boolean = false,
    /** Сколько Mac озвучивал каждое предложение, мс (для сравнения режимов). */
    val audioMs: List<Int> = emptyList(),
    val whisper: Boolean = false,
    /** Первый токен / весь ответ модели, мс. */
    val firstMs: Int = 0,
    val totalMs: Int = 0,
)

/** One ❓ question and its answer (null while the Mac thinks). */
data class ChatAsk(val id: Int, val q: String, val answer: AskAnswer? = null, val error: String = "")

data class ChatState(
    val id: String,
    val topic: ChatTopic,
    val level: String,
    val messages: List<ChatMsg> = emptyList(),
    /** Ждём ответа собеседника. */
    val busy: Boolean = false,
    val hints: List<ChatPair> = emptyList(),
    val chunks: List<ChatPair> = emptyList(),
    val sample: ChatPair? = null,
    val brief: ChatBrief? = null,
    /** «Перед разговором» is shown (opens at the start, 📋 reopens it). */
    val briefOpen: Boolean = false,
    /** ❓ questions of this conversation, oldest first. */
    val asks: List<ChatAsk> = emptyList(),
    /** Keys of words and phrases already in review (wordKey / phrase text lowercase): marked ✓. */
    val saved: Set<String> = emptySet(),
    val goalsDone: Set<String> = emptySet(),
    val ended: Boolean = false,
    val error: String = "",
)

/**
 * «Живой разговор» с персонажем на Mac (pipeline/chat.py через server.py).
 *
 * Реплика уходит POST-запросом и ждёт итог (ответ, перевод, исправление, подсказки); пока модель пишет,
 * по WebSocket ([MacLink.chatEvents]) приходят текст по мере набора и готовые предложения — их сразу
 * читает голос телефона или (с голосом Mac) Mac присылает клип на каждое предложение.
 * Разговор живёт здесь (не в экране), поэтому выход в другие вкладки его не обрывает.
 */
class LiveChat(
    private val context: Context,
    private val mac: MacLink,
    private val prefs: Prefs,
    private val db: AppDatabase,
    private val userData: UserData,
    private val lexicon: LexiconRepository,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _state = MutableStateFlow<ChatState?>(null)
    val state: StateFlow<ChatState?> = _state.asStateFlow()

    private var scope: CoroutineScope? = null
    private var tts: SpeechTts? = null
    private var clips: ClipPlayer? = null
    private val dir = File(context.cacheDir, "chat")

    /** Последний ход сервера, который уже пришёл целиком (события старше игнорируем). */
    private var serverTurn = 0
    /** Ход, чьи предложения сейчас можно играть (-1 — ничего). */
    @Volatile private var playTurn = -1
    /** Голос текущего хода: выбирается при отправке. */
    private var turnVoice = ChatVoice.NONE
    private var turnWhisper = false
    /** Реплику целиком уже отдали голосу телефона (предложения по WebSocket не пришли вовремя). */
    private var wholeQueued = false
    /** Скачивание клипов идёт параллельно, а в очередь они встают строго по порядку. */
    private var lastDownload: Job? = null
    /** Предложения текущего хода по номеру — для голоса телефона и запасного чтения. */
    private val sentences = HashMap<Int, String>()
    private var nextKey = 0
    private val _stats = MutableStateFlow(
        runCatching { json.decodeFromString<TopicStats>(prefs.chatStats).topics }.getOrDefault(emptyMap()),
    )
    /** Per topic id: how it went (the Mac keeps the history; the last answer is cached for when it is away). */
    val stats: StateFlow<Map<String, TopicStat>> = _stats.asStateFlow()

    /** Ask the Mac how the topics went (the topic list shows «✓ 3 раза · вчера»). */
    suspend fun refreshStats() {
        val r = mac.postJson("/chat/stats", "{}")?.takeIf { it.code == 200 } ?: return
        val s = runCatching { json.decodeFromString<TopicStats>(r.body) }.getOrNull() ?: return
        _stats.value = s.topics
        prefs.chatStats = r.body
    }

    // ---------------------------------------------------------------- «Для вас» and «Тема дня»

    private val _suggested = MutableStateFlow(
        runCatching { json.decodeFromString<SuggestedTopics>(prefs.chatSuggested).topics }.getOrDefault(emptyList()),
    )
    /** Topics the Mac suggested from the learner's gaps, newest first. */
    val suggested: StateFlow<List<ChatTopic>> = _suggested.asStateFlow()
    private val _suggesting = MutableStateFlow(false)
    val suggesting: StateFlow<Boolean> = _suggesting.asStateFlow()
    private val _suggestError = MutableStateFlow("")
    /** Why the last suggestion failed ("" — fine). */
    val suggestError: StateFlow<String> = _suggestError.asStateFlow()

    // ---------------------------------------------------------------- «Истории» (story chains)

    private val _chains = MutableStateFlow(
        runCatching { json.decodeFromString<StoryChains>(prefs.chatChains).chains }.getOrDefault(emptyList()),
    )
    /** Story chains with progress, newest first (the Mac keeps them; cached for when it is away). */
    val chains: StateFlow<List<StoryChain>> = _chains.asStateFlow()
    private val _chainBusy = MutableStateFlow(false)
    val chainBusy: StateFlow<Boolean> = _chainBusy.asStateFlow()
    private val _chainError = MutableStateFlow("")
    val chainError: StateFlow<String> = _chainError.asStateFlow()

    suspend fun refreshChains() {
        val r = mac.postJson("/chat/chains", "{}")?.takeIf { it.code == 200 } ?: return
        val c = runCatching { json.decodeFromString<StoryChains>(r.body) }.getOrNull() ?: return
        _chains.value = c.chains
        prefs.chatChains = r.body
    }

    /** «Новая история»: the Mac writes a story from the learner's gaps and life (~30–60 s). */
    suspend fun newChain(level: String) {
        if (_chainBusy.value) return
        _chainBusy.value = true
        _chainError.value = ""
        try {
            val r = mac.postJson("/chat/chain/new", json.encodeToString(ChainBody(level, about())))
            val c = r?.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<NewStoryChain>(it.body).chain }.getOrNull() }
            if (c == null) {
                _chainError.value = if (r == null) str(R.string.chat_err_offline) else str(R.string.chat_err_story, r.code)
                return
            }
            refreshChains()
        } finally {
            _chainBusy.value = false
        }
    }

    suspend fun deleteChain(id: String) {
        mac.postJson("/chat/chain/delete", """{"id":"$id"}""")
        refreshChains()
    }

    /** A topic to start as soon as the chat screen can (opened from «Тема дня» on Home). */
    var pendingTopic: ChatTopic? = null

    /** Ask the Mac for new topics («Предложить темы», and once a day automatically for «Тема дня»). */
    suspend fun suggest(level: String, n: Int = SUGGEST_N) {
        if (_suggesting.value) return
        _suggesting.value = true
        _suggestError.value = ""
        try {
            val have = (CHAT_TOPICS + _suggested.value).map { it.title }
            val body = json.encodeToString(SuggestBody(level, about(), have, n))
            val r = mac.postJson("/chat/suggest", body)
            val got = r?.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<SuggestedTopics>(it.body) }.getOrNull() }
            if (got == null || got.topics.isEmpty()) {
                _suggestError.value = if (r == null) str(R.string.chat_err_offline) else str(R.string.chat_err_suggest, r.code)
                return
            }
            val day = today()
            saveSuggested((got.topics.map { it.copy(day = day) } + _suggested.value).distinctBy { it.id }.take(SUGGEST_KEEP))
        } finally {
            _suggesting.value = false
        }
    }

    /** «✕» on a suggested topic. */
    fun dismiss(id: String) = saveSuggested(_suggested.value.filter { it.id != id })

    private fun saveSuggested(list: List<ChatTopic>) {
        _suggested.value = list
        prefs.chatSuggested = json.encodeToString(SuggestedTopics(list))
    }

    /** «Тема дня»: the newest suggestion not practised yet. */
    fun topicOfDay(stats: Map<String, TopicStat> = _stats.value): ChatTopic? =
        _suggested.value.firstOrNull { stats[it.id] == null }

    /** The opening line waits until the learner closes «Перед разговором». */
    private val held = MutableStateFlow(false)

    private data class Play(val turn: Int, val text: String, val file: File?)
    private var queue = Channel<Play>(Channel.UNLIMITED)
    /** Клипы Mac по ключу реплики — для «послушать ещё раз». */
    private val msgClips = HashMap<Int, MutableList<File>>()

    var voice: ChatVoice
        get() = ChatVoice.of(prefs.chatVoice)
        set(v) {
            prefs.chatVoice = v.key
            if (v == ChatVoice.NONE) stopAudio()
        }

    var whisper: Boolean
        get() = prefs.chatWhisper
        set(v) {
            prefs.chatWhisper = v
        }

    // ---------------------------------------------------------------- жизненный цикл

    fun start(topic: ChatTopic, level: String) {
        end()
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        scope = s
        dir.deleteRecursively()
        dir.mkdirs()
        serverTurn = 0
        nextKey = 0
        msgClips.clear()
        tts = SpeechTts(context).also { it.setCharacters(listOf(Character(PARTNER, topic.gender))) }
        clips = ClipPlayer(context)
        queue = Channel(Channel.UNLIMITED)
        val id = newId()
        _state.value = ChatState(id, topic, level, busy = true, briefOpen = true)
        held.value = true
        s.launch { mac.chatEvents.collect { onEvent(it) } }
        s.launch { playLoop() }
        s.launch { send(null) }
        s.launch {
            val keys = withContext(Dispatchers.IO) { runCatching { db.words().keys().first() }.getOrDefault(emptyList()) }
            _state.update { it?.copy(saved = it.saved + keys) }
        }
    }

    /** Закончить разговор (Mac закроет процесс модели). */
    fun end() {
        val st = _state.value
        _state.value = null
        held.value = false
        stopAudio()
        scope?.cancel()
        scope = null
        tts?.shutdown()
        tts = null
        clips?.release()
        clips = null
        if (st != null) {
            CoroutineScope(Dispatchers.IO).launch { mac.postJson("/chat/${st.id}/end", "{}") }
        }
    }

    // ---------------------------------------------------------------- реплики

    /** Отправить реплику ученика. */
    fun say(text: String, spoken: Boolean) {
        val t = text.trim()
        val st = _state.value ?: return
        if (t.isEmpty() || st.busy) return
        val s = scope ?: return
        s.launch {
            if (spoken) runCatching { userData.recordSpeaking() }
            send(t)
        }
    }

    /** Повторить то, что не дошло: начало разговора или последнюю реплику ученика. */
    fun retry() {
        val st = _state.value ?: return
        if (st.busy) return
        val failed = st.messages.lastOrNull()?.takeIf { it.mine && it.failed }
        if (st.messages.isNotEmpty() && failed == null) return
        _state.update { it?.copy(messages = it.messages.filter { m -> m.key != failed?.key }) }
        scope?.launch { send(failed?.text) }
    }

    /** text == null — начало разговора (собеседник говорит первым). */
    private suspend fun send(text: String?) {
        val st = _state.value ?: return
        stopAudio()
        turnVoice = voice.let { if (it == ChatVoice.MAC && !mac.state.value.macAudio) ChatVoice.PHONE else it }
        turnWhisper = whisper
        sentences.clear()
        wholeQueued = false
        lastDownload = null
        val myKey = if (text != null) nextKey++ else -1
        val replyKey = nextKey++
        playTurn = serverTurn + 1
        _state.update {
            it?.copy(
                busy = true, error = "", hints = emptyList(), chunks = emptyList(), sample = null,
                messages = it.messages + listOfNotNull(
                    text?.let { t -> ChatMsg(myKey, mine = true, text = t) },
                    ChatMsg(replyKey, mine = false, text = "", pending = true),
                ),
            )
        }
        val audio = turnVoice == ChatVoice.MAC
        val path: String
        val body: String
        if (text == null) {
            pushProgress()
            path = "/chat/start"
            body = json.encodeToString(StartBody(st.id, st.level, st.topic, about(), audio = audio, whisper = turnWhisper))
        } else {
            path = "/chat/${st.id}/say"
            body = json.encodeToString(SayBody(text, audio, turnWhisper))
        }
        var reply = mac.postJson(path, body)
        if (reply?.code == 404 && text != null) {
            // Mac перезапускали — разговор начинаем заново с той же историей.
            pushProgress()
            serverTurn = 0
            playTurn = 1
            reply = mac.postJson(
                "/chat/start",
                json.encodeToString(
                    StartBody(st.id, st.level, st.topic, about(), history(), text, audio, turnWhisper),
                ),
            )
        }
        val r = reply?.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<ChatReply>(it.body) }.getOrNull() }
        if (r == null) {
            val why = when {
                reply == null -> str(R.string.chat_err_offline)
                reply.code == 502 -> str(R.string.chat_err_no_model)
                else -> str(R.string.chat_err_code, reply.code)
            }
            _state.update { s ->
                s?.copy(
                    busy = false, error = why,
                    messages = s.messages.filter { it.key != replyKey }.map { if (it.key == myKey) it.copy(failed = true) else it },
                )
            }
            return
        }
        serverTurn = r.turn
        _state.update { s ->
            s?.copy(
                busy = false,
                hints = r.hints,
                chunks = r.chunks,
                sample = r.sample,
                brief = r.brief ?: s.brief,
                goalsDone = s.goalsDone + r.goals_done,
                ended = r.end,
                messages = s.messages.map {
                    when (it.key) {
                        replyKey -> it.copy(
                            text = r.reply, ru = r.ru, words = r.words, pending = false,
                            firstMs = r.firstMs, totalMs = r.totalMs, whisper = turnWhisper && turnVoice == ChatVoice.MAC,
                        )
                        myKey -> it.copy(fix = r.fix)
                        else -> it
                    }
                },
            )
        }
        // Предложения не пришли по WebSocket (соединение моргнуло) или Mac не озвучит — читает телефон.
        if (turnVoice == ChatVoice.MAC && !r.audio) turnVoice = ChatVoice.PHONE
        if (turnVoice == ChatVoice.PHONE && sentences.isEmpty() && playTurn == r.turn) {
            wholeQueued = true
            enqueue(Play(r.turn, r.reply, null))
        }
    }

    /**
     * Progress snapshot to the Mac (pipeline/learner.py) before a conversation starts: the character then knows
     * which words to repeat, which frequent words are new and which are known. An older Mac (404) or an error
     * just means a conversation without it.
     */
    private suspend fun pushProgress() {
        runCatching {
            val snap = withContext(Dispatchers.IO) { ProgressSnapshot.build(db) }
            mac.postJson("/progress", json.encodeToString(snap))
        }.onFailure { runCatching { Log.w("LiveChat", "progress", it) } }
    }

    private fun currentReplyKey(): Int? = _state.value?.messages?.lastOrNull { !it.mine }?.key

    /** События текущего хода; ход, который ученик прервал (playTurn сброшен), молчит. */
    private fun onEvent(ev: JsonObject) {
        val st = _state.value ?: return
        if (ev["chat"]?.jsonPrimitive?.content != st.id) return
        val turn = ev["turn"]?.jsonPrimitive?.intOrNull ?: return
        val type = ev["type"]?.jsonPrimitive?.content
        if (type == "chat.delta") {
            if (turn <= serverTurn) return
        } else if (turn != playTurn) {
            return
        }
        when (type) {
            "chat.delta" -> {
                val text = ev["text"]?.jsonPrimitive?.content ?: return
                _state.update { s ->
                    s?.copy(messages = s.messages.map { if (!it.mine && it.pending) it.copy(text = text) else it })
                }
            }
            "chat.sentence" -> {
                val seq = ev["seq"]?.jsonPrimitive?.intOrNull ?: return
                val text = ev["text"]?.jsonPrimitive?.content ?: return
                sentences[seq] = text
                if (turnVoice == ChatVoice.PHONE && !wholeQueued) enqueue(Play(turn, text, null))
            }
            "chat.audio" -> {
                if (turnVoice != ChatVoice.MAC) return
                val name = ev["name"]?.jsonPrimitive?.content ?: return
                val seq = ev["seq"]?.jsonPrimitive?.intOrNull ?: 0
                val ms = ev["ms"]?.jsonPrimitive?.intOrNull ?: 0
                val key = currentReplyKey() ?: return
                _state.update { s ->
                    s?.copy(messages = s.messages.map { if (it.key == key) it.copy(audioMs = it.audioMs + ms) else it })
                }
                val file = File(dir, "$name.wav")
                val prev = lastDownload
                lastDownload = scope?.launch {
                    val ok = mac.download("/chat/audio/$name", file)
                    prev?.join()
                    if (ok) msgClips.getOrPut(key) { mutableListOf() }.add(file)
                    enqueue(Play(turn, sentences[seq] ?: "", file.takeIf { ok }))
                }
            }
            "chat.audio_error" -> {
                if (turnVoice != ChatVoice.MAC) return
                val seq = ev["seq"]?.jsonPrimitive?.intOrNull ?: return
                sentences[seq]?.let { enqueue(Play(turn, it, null)) }
            }
        }
    }

    // ---------------------------------------------------------------- звук

    private fun enqueue(p: Play) {
        if (voice == ChatVoice.NONE) return
        queue.trySend(p)
    }

    /** Show or close «Перед разговором». Closing it lets the opening line speak (it waits while you read). */
    fun showBrief(open: Boolean) {
        _state.update { it?.copy(briefOpen = open) }
        if (!open) held.value = false
    }

    private suspend fun playLoop() {
        for (p in queue) {
            if (p.turn >= 0) held.first { !it } // only the character's lines wait; 🔊 on hints and the brief plays at once
            if (p.turn != playTurn) continue
            val file = p.file
            // One broken clip must not end the loop: then the rest of the conversation would be silent.
            try {
                if (file != null) {
                    clips?.play(file.path, p.text)
                } else if (p.text.isNotBlank()) {
                    tts?.speak(p.text, prefs.rate, PARTNER)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("LiveChat", "play", e)
            }
        }
    }

    /** Замолчать (ученик начал говорить или отправил реплику). */
    fun stopAudio() {
        playTurn = -1
        while (queue.tryReceive().isSuccess) Unit
        clips?.stop()
        tts?.stop()
    }

    /** Послушать реплику ещё раз: клипы Mac, если есть, иначе голос телефона. */
    fun replay(msg: ChatMsg) {
        stopAudio()
        val turn = -2
        playTurn = turn
        val files = msgClips[msg.key].orEmpty().filter { it.exists() }
        if (files.isNotEmpty()) {
            files.forEach { queue.trySend(Play(turn, "", it)) }
        } else {
            queue.trySend(Play(turn, msg.text, null))
        }
    }

    /** Прочитать подсказку или исправление голосом телефона (сразу, без очереди). */
    fun speak(text: String) {
        stopAudio()
        playTurn = -3
        queue.trySend(Play(-3, dropNumberGloss(text), null))
    }

    // ---------------------------------------------------------------- итог

    /** Исправленные фразы разговора → в повторение. Возвращает число новых карточек. */
    suspend fun saveFixes(): Int {
        val st = _state.value ?: return 0
        val list = st.messages.mapNotNull { it.fix }.distinctBy { it.es.lowercase() }
            .map { Phrase(id = "", es = it.es, ru = it.ru.ifBlank { it.es }) }
        if (list.isEmpty()) return 0
        return userData.addPhrases(list, label = "разговор: ${st.topic.title}")
    }

    // ---------------------------------------------------------------- ❓ and saving to review

    private var nextAsk = 0

    /** ❓ «Как сказать…»: the Mac answers with the dialogue as context (a separate call, not the character). */
    fun ask(question: String) {
        val q = question.trim()
        val st = _state.value ?: return
        val s = scope ?: return
        if (q.isEmpty()) return
        val id = nextAsk++
        _state.update { it?.copy(asks = it.asks + ChatAsk(id, q)) }
        s.launch {
            val r = mac.postJson("/chat/${st.id}/ask", json.encodeToString(AskBody("how", q, "", st.level, st.topic)))
            val a = r?.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<AskAnswer>(it.body) }.getOrNull() }
            val err = when {
                a != null -> ""
                r == null -> str(R.string.chat_err_offline)
                else -> str(R.string.chat_err_no_answer, r.code)
            }
            _state.update { s2 -> s2?.copy(asks = s2.asks.map { if (it.id == id) it.copy(answer = a, error = err) else it }) }
        }
    }

    /** A word tapped in a partner's line: its dictionary form and meaning (offline dictionary first, else the Mac). */
    suspend fun lookupWord(word: String, sentence: String): WordInfo? {
        val st = _state.value ?: return null
        lexicon.get().ru(word)?.let { return WordInfo(word.trim().lowercase(), it) }
        val r = mac.postJson("/chat/${st.id}/ask", json.encodeToString(AskBody("word", word, sentence, st.level, st.topic)))
        return r?.takeIf { it.code == 200 }
            ?.let { runCatching { json.decodeFromString<AskAnswer>(it.body).word }.getOrNull() }
            ?.takeIf { it.es.isNotBlank() }
    }

    /**
     * A word from the chat → review (one card per dictionary form, like from a book). The chat line is its example;
     * on a word already saved the example is added. Translation: the dictionary one if known, else [ru].
     */
    suspend fun saveWord(es: String, ru: String, form: String = "", sentence: String = "", sentenceRu: String = ""): SaveResult {
        val head = dropNumberGloss(es).trim()
        val now = System.currentTimeMillis()
        val examples = if (sentence.isBlank()) emptyList()
        else listOf(WordExample(form.ifBlank { head }, sentence, sentenceRu, ru, "", CHAT_BOOK, now))
        val card = SavedWord(
            key = wordKey(head), word = head, lemma = head, ru = lexicon.get().ru(head) ?: ru, grammar = "",
            sentence = sentence, sentenceRu = sentenceRu, bookId = CHAT_BOOK, createdAt = now, due = now,
            examples = examples,
        )
        val r = userData.saveWord(card)
        _state.update { it?.copy(saved = it.saved + card.key) }
        return r
    }

    /** A phrase from the chat (a reply, a fix, a ❓ answer) → review. False if it was already there. */
    suspend fun savePhrase(es: String, ru: String): Boolean {
        val st = _state.value ?: return false
        val text = dropNumberGloss(es).trim()
        val n = userData.addPhrases(listOf(Phrase(id = "", es = text, ru = ru.ifBlank { text })), label = "разговор: ${st.topic.title}")
        _state.update { it?.copy(saved = it.saved + text.lowercase()) }
        return n > 0
    }

    // ---------------------------------------------------------------- данные для Mac

    /** Ответы «Обо мне» — собеседник знает, кто вы (последний ответ на каждый вопрос). */
    private suspend fun about(): List<AboutFact> = runCatching {
        val items = db.inbox().allOnce().filter { it.kind == InboxItem.ABOUT }
        items.groupBy { it.ref }.mapNotNull { (ref, list) ->
            val q = ABOUT_QUESTIONS.firstOrNull { it.id == ref } ?: return@mapNotNull null
            val a = list.maxBy { it.createdAt }.ru.trim()
            if (a.isEmpty()) null else AboutFact(q.ru, a)
        }
    }.onFailure { Log.w("LiveChat", "about", it) }.getOrDefault(emptyList())

    private fun history(): List<HistoryItem> {
        val msgs = _state.value?.messages.orEmpty().filter { !it.pending && !it.failed }
        val out = ArrayList<HistoryItem>()
        var user = "[START]"
        for (m in msgs) {
            if (m.mine) user = m.text else {
                out += HistoryItem(user, m.text)
                user = ""
            }
        }
        return out
    }

    @Serializable
    private data class AboutFact(val q: String, val a: String)

    @Serializable
    private data class HistoryItem(val user: String, val reply: String)

    @Serializable
    private data class StartBody(
        val chat: String,
        val level: String,
        val topic: ChatTopic,
        val about: List<AboutFact>,
        val history: List<HistoryItem> = emptyList(),
        val text: String = "",
        val audio: Boolean = false,
        val whisper: Boolean = false,
    )

    @Serializable
    private data class ChainBody(val level: String, val about: List<AboutFact>)

    @Serializable
    private data class SuggestBody(val level: String, val about: List<AboutFact>, val have: List<String>, val n: Int)

    @Serializable
    private data class AskBody(val kind: String, val q: String, val sentence: String, val level: String, val topic: ChatTopic)

    @Serializable
    private data class SayBody(val text: String, val audio: Boolean, val whisper: Boolean)

    companion object {
        /** bookId of word cards saved from «Живой разговор». */
        const val CHAT_BOOK = "chat"
        /** Topics per «Предложить темы», and how many suggestions are kept. */
        const val SUGGEST_N = 4
        const val SUGGEST_KEEP = 12
        private const val PARTNER = "partner"

        /** id разговора: 12 hex-символов (сервер проверяет ^[a-f0-9]{8,32}$). */
        fun newId(): String {
            val b = ByteArray(6)
            SecureRandom().nextBytes(b)
            return b.joinToString("") { "%02x".format(it) }
        }
    }
}

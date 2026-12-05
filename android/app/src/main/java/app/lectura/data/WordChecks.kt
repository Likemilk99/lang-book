package app.lectura.data

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * «Проверить перевод» (docs/review.md): the learner doubts a card's translation, the Mac re-checks it with the model
 * (pipeline/wordcheck.py) and a fix lands on the card in the background, while the review goes on.
 *
 * A request is a [WordCheck] row (status pending) written through [UserData], so it survives leaving home or closing
 * the app. Pending checks go to POST /words/check whenever the Mac is reachable: on connect, on a new request, in the
 * hourly [ProgressSyncWorker]. Answers come over the WebSocket (`check.done` / `check.error`) or, if that was missed,
 * from the server's cache on the next send.
 */
class WordChecks(
    private val prefs: Prefs,
    private val db: AppDatabase,
    private val userData: UserData,
    private val mac: MacLink,
    private val scope: CoroutineScope,
) {
    /** Checks by card key. */
    val all: Flow<Map<String, WordCheck>> = db.wordChecks().all().map { list -> list.associateBy { it.key } }

    private val _inFlight = MutableStateFlow<Set<String>>(emptySet())
    /** Card keys the Mac has accepted and is checking now. */
    val inFlight: StateFlow<Set<String>> = _inFlight.asStateFlow()

    private val _changed = MutableSharedFlow<SavedWord>(extraBufferCapacity = 16)
    /** A card whose translation just changed (fix, undo, redo): an open review session swaps its copy. */
    val changed: SharedFlow<SavedWord> = _changed.asSharedFlow()

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val mutex = Mutex()

    fun start() {
        scope.launch { mac.checkEvents.collect { runCatching { onEvent(it) }.onFailure { Log.w(TAG, "event", it) } } }
        // The Mac connected — send what was waiting for it.
        scope.launch {
            mac.state.map { it.status in CONNECTED }.distinctUntilChanged().collect { online ->
                // Gone: its answers can't arrive now; they come from the cache on the next connect.
                if (online) flush() else _inFlight.value = emptySet()
            }
        }
    }

    /** The (!) on a card. */
    fun request(card: SavedWord) {
        scope.launch {
            userData.requestCheck(card)
            flush()
        }
    }

    fun cancel(key: String) {
        scope.launch {
            userData.cancelCheck(key)
            _inFlight.update { it - key }
        }
    }

    /** «Вернуть как было» ([undo]) or «Применить снова». */
    fun revert(key: String, undo: Boolean) {
        scope.launch { userData.revertCheck(key, undo)?.let { _changed.emit(it) } }
    }

    /** Try again after an error. */
    fun retry(key: String) {
        scope.launch {
            db.words().byKey(key)?.let { userData.requestCheck(it) }
            flush()
        }
    }

    /** Send pending checks to the Mac and apply the answers it already has. false — the Mac is away or failed. */
    suspend fun flush(): Boolean = mutex.withLock {
        if (prefs.macCode.isBlank()) return@withLock false
        withContext(Dispatchers.IO) {
            runCatching {
                val pending = db.wordChecks().pending()
                if (pending.isEmpty()) return@runCatching true
                val items = pending.mapNotNull { c ->
                    val card = db.words().byKey(c.key)
                    when {
                        card == null -> { userData.cancelCheck(c.key); null }
                        // The translation changed since the request (a dictionary update): ask about the new one.
                        card.ru != c.sentRu -> { userData.requestCheck(card); CheckItem.of(card) }
                        else -> CheckItem.of(card)
                    }
                }
                if (items.isEmpty()) return@runCatching true
                val host = mac.locate() ?: return@runCatching false
                val body = json.encodeToString(CheckRequest.serializer(), CheckRequest(items))
                val reply = http.newCall(
                    Request.Builder().url("http://$host/words/check").header(MacLink.HEADER, prefs.macCode)
                        .post(body.toRequestBody("application/json".toMediaType())).build(),
                ).execute().use { r ->
                    if (r.code == 404) {
                        items.forEach { userData.failCheck(it.key, it.ru, OLD_SERVER_ERROR) }
                        return@runCatching false
                    }
                    if (!r.isSuccessful) error("words/check: HTTP ${r.code}")
                    json.decodeFromString(CheckReply.serializer(), r.body.string())
                }
                _inFlight.update { it + reply.pending }
                reply.results.forEach { apply(it) }
                true
            }.onFailure { Log.w(TAG, "flush", it) }.getOrDefault(false)
        }
    }

    private suspend fun onEvent(msg: JsonObject) {
        when (msg["type"]?.jsonPrimitive?.content) {
            "check.done" -> apply(json.decodeFromJsonElement(CheckResult.serializer(), msg))
            "check.error" -> {
                val key = msg["key"]?.jsonPrimitive?.content ?: return
                _inFlight.update { it - key }
                userData.failCheck(key, msg["ru"]?.jsonPrimitive?.content.orEmpty(), msg["text"]?.jsonPrimitive?.content.orEmpty())
            }
        }
    }

    private suspend fun apply(r: CheckResult) {
        _inFlight.update { it - r.key }
        userData.applyCheck(r.key, r.ru, r.verdict, r.newRu, r.note)?.let { _changed.emit(it) }
    }

    /** A card as the Mac checks it (contract: pipeline/wordcheck.py clean_item). */
    @Serializable
    data class CheckItem(
        val key: String,
        val word: String,
        val lemma: String,
        val ru: String,
        val kind: String,
        val grammar: String,
        val examples: List<Example>,
    ) {
        @Serializable
        data class Example(val es: String, val ru: String)

        companion object {
            fun of(card: SavedWord) = CheckItem(
                key = card.key, word = card.word, lemma = card.lemma, ru = card.ru, kind = card.kind,
                grammar = card.grammar,
                examples = card.allExamples.filter { it.sentence.isNotBlank() && it.sentence != card.word }
                    .take(3).map { Example(it.sentence, it.sentenceRu) },
            )
        }
    }

    @Serializable
    private data class CheckRequest(val items: List<CheckItem>)

    @Serializable
    data class CheckResult(val key: String, val ru: String, val verdict: String, val newRu: String = "", val note: String = "")

    @Serializable
    private data class CheckReply(val results: List<CheckResult> = emptyList(), val pending: List<String> = emptyList())

    companion object {
        private const val TAG = "WordChecks"

        /**
         * The error stored on a check when the Mac server is too old for /words/check. It is a stored value
         * (DB, backup, sync), so it stays as it is; the card shows it through a string resource instead.
         */
        const val OLD_SERVER_ERROR = "Обновите сервер на Mac: он ещё не умеет проверять переводы"
        /** Stored when the card's translation changed while its check was waiting; shown like [OLD_SERVER_ERROR]. */
        const val CHANGED_ERROR = "Перевод уже изменился — проверьте ещё раз"
        private val CONNECTED = setOf(MacLink.Status.IDLE, MacLink.Status.BUSY)
    }
}

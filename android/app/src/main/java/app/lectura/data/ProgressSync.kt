package app.lectura.data

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.room.withTransaction
import app.lectura.model.Phrase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Progress sync with the web version through the home server (pipeline/userstate.py, docs/progress-sync.md).
 *
 * The phone stays the source of truth. The web version doesn't change data: it records its actions (ops) on the Mac.
 * Here we pull the ops not applied yet, apply them through [UserData] — the same functions as the phone's own
 * answers, with the op's time — in one transaction together with the number of the last applied op (meta
 * [MetaKeys.WEB_OPS_APPLIED]), so each op is applied exactly once. Then the full snapshot (the backup format) goes
 * back to the Mac, and the web version shows it.
 *
 * Runs when the app opens or comes back, after a review session, and hourly in the background on Wi-Fi
 * ([ProgressSyncWorker]). Without the Mac (away from home, no code) it simply does nothing.
 * Pending crash reports ([CrashReports]) are sent first, on the same occasions.
 */
class ProgressSync(
    private val context: Context,
    private val prefs: Prefs,
    private val db: AppDatabase,
    private val userData: UserData,
    private val mac: MacLink,
    private val scope: CoroutineScope,
) {
    data class State(
        /** Last successful sync, ms (0 — never). */
        val at: Long = 0,
        /** Ops applied in the last sync. */
        val applied: Int = 0,
        val error: String = "",
        val running: Boolean = false,
    )

    private val _state = MutableStateFlow(State(at = prefs.progressSyncAt))
    val state: StateFlow<State> = _state.asStateFlow()

    private val mutex = Mutex()
    private var lastRequest = 0L
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    /** Sync soon, at most once a minute unless [force] (after a review session). */
    fun request(force: Boolean = false) {
        if (prefs.macCode.isBlank()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastRequest < MIN_GAP_MS) return
        lastRequest = now
        scope.launch { run() }
    }

    /** One sync. Returns false when the Mac is away or something failed (the next run tries again). */
    suspend fun run(): Boolean = mutex.withLock {
        if (prefs.macCode.isBlank()) return@withLock false
        _state.value = _state.value.copy(running = true)
        val r = runCatching {
            withContext(Dispatchers.IO) {
                val host = mac.locate() ?: error("Mac не найден")
                sendCrashes(host)
                syncWith(host)
            }
        }
        _state.value = r.fold(
            onSuccess = { n ->
                val now = System.currentTimeMillis()
                prefs.progressSyncAt = now
                State(at = now, applied = n)
            },
            onFailure = { State(at = _state.value.at, error = it.message ?: it.toString()) },
        )
        r.exceptionOrNull()?.let { runCatching { Log.i("ProgressSync", "sync: ${it.message}") } }
        r.isSuccess
    }

    private suspend fun syncWith(host: String): Int {
        val after = db.meta().get(MetaKeys.WEB_OPS_APPLIED)?.toLongOrNull() ?: 0L
        val pulled = json.decodeFromString<PullReply>(post(host, "/state/pull", """{"after":$after}"""))
        val applied = if (pulled.ops.isEmpty()) 0 else applyOps(pulled.ops)
        val last = db.meta().get(MetaKeys.WEB_OPS_APPLIED)?.toLongOrNull() ?: 0L
        val backup = userData.backup()
        post(host, "/state/push", json.encodeToString(PushBody.serializer(), PushBody(last, System.currentTimeMillis(), prefs.deviceId, backup)))
        return applied
    }

    /**
     * Apply ops in order in one transaction with the new «last applied» number. An op of a kind this version doesn't
     * know stops here (it waits for an app update) — skipping it would lose it.
     */
    private suspend fun applyOps(ops: List<WebOp>): Int {
        if (db.meta().get(MetaKeys.WEB_SYNC_BACKUP) == null && db.words().count() > 0) {
            // Before the web version first changes anything — a copy next to the 0.14 one (Android/data/app.lectura/files/).
            runCatching {
                val dir = context.getExternalFilesDir(null) ?: context.filesDir
                userData.exportTo(Uri.fromFile(File(dir, "backup-before-web-sync.json")))
            }.onFailure { Log.w("ProgressSync", "safety backup failed", it) }
        }
        var n = 0
        db.withTransaction {
            for (op in ops) {
                if (op.kind !in WebOp.KINDS) {
                    Log.w("ProgressSync", "unknown op ${op.kind} #${op.id}: waiting for an app update")
                    break
                }
                apply(op)
                db.meta().put(AppMeta(MetaKeys.WEB_OPS_APPLIED, op.id.toString()))
                n++
            }
            db.meta().put(AppMeta(MetaKeys.WEB_SYNC_BACKUP, "1"))
        }
        if (n > 0) runCatching { userData.consolidateWords() } // words saved on the web may be forms of saved ones
        return n
    }

    private suspend fun apply(op: WebOp) {
        val at = op.at
        when (op.kind) {
            "review" -> db.words().byKey(op.key)?.let { userData.recordReview(it, op.grade, op.stage, at) }
            "practice" -> db.words().byKey(op.key)?.let { userData.recordPractice(it, op.correct, at) }
            "free" -> userData.recordFreeExercise(op.correct, at)
            "speaking" -> userData.recordSpeaking(at)
            "read" -> userData.recordSentenceRead(at, op.n)
            "progress" -> {
                val cur = db.progress().get(op.book)
                if (cur == null || cur.updatedAt < at) userData.saveProgress(op.book, op.chapter, op.sentence, at)
            }
            "save_word" -> op.card?.let { c -> userData.saveWord(c.toSavedWord(at), op.known, at) }
            "add_phrases" -> userData.addPhrases(op.phrases.map { Phrase(id = it.id, es = it.es, ru = it.ru.ifBlank { it.es }) }, op.label, at)
            "delete_word" -> userData.deleteWord(op.key)
            "grammar" -> if (op.topic.isNotBlank() && op.total > 0) {
                userData.recordGrammarSession(op.topic, op.level, op.right.coerceIn(0, op.total), op.total, op.shown, at)
            }
            // Study time in the web version: added to the day of the op's time, like the phone's own StudyTimer.
            "time" -> StudyKind.of(op.study)?.let { userData.addStudyTime(dayOf(at), it.key, op.ms) }
        }
    }

    /** Pending crash reports ([CrashReports]) go along with every sync; a failure here never stops the sync. */
    private fun sendCrashes(host: String) {
        runCatching {
            val n = CrashReports(File(context.filesDir, "crashes")).send { text ->
                http.newCall(
                    Request.Builder().url("http://$host/crash").header(MacLink.HEADER, prefs.macCode)
                        .post(text.toRequestBody("text/plain; charset=utf-8".toMediaType())).build(),
                ).execute().use { it.isSuccessful }
            }
            if (n > 0) Log.i("ProgressSync", "crash reports sent: $n")
        }
    }

    private fun post(host: String, path: String, body: String): String =
        http.newCall(
            Request.Builder().url("http://$host$path").header(MacLink.HEADER, prefs.macCode)
                .post(body.toRequestBody("application/json".toMediaType())).build(),
        ).execute().use { r ->
            if (r.code == 409) error("Mac синхронизируется с другим телефоном")
            if (!r.isSuccessful) error("$path: HTTP ${r.code}")
            r.body.string()
        }

    @Serializable
    private data class PullReply(val ops: List<WebOp> = emptyList())

    @Serializable
    private data class PushBody(val applied: Long, val deviceAt: Long, val device: String, val backup: Backup)

    companion object {
        private const val MIN_GAP_MS = 60_000L
    }
}

/** An action of the web version (pipeline/userstate.py clean_op): one class for all kinds, unused fields default. */
@Serializable
data class WebOp(
    val id: Long,
    val kind: String,
    val at: Long,
    val key: String = "",
    val grade: Int = 0,
    /** review: stage change −1 / 0 / +1. */
    val stage: Int = 0,
    val correct: Boolean = false,
    /** read: sentences read. */
    val n: Int = 1,
    val book: String = "",
    val chapter: Int = 0,
    val sentence: Int = 0,
    val card: WebCard? = null,
    val known: Boolean = false,
    val phrases: List<WebPhrase> = emptyList(),
    val label: String = "веб",
    /** grammar: a practice session — the topic, its level, right answers of total, the exercise ids shown. */
    val topic: String = "",
    val level: String = "",
    val right: Int = 0,
    val total: Int = 0,
    val shown: List<String> = emptyList(),
    /** time: the «Время занятий» kind (StudyKind.key) and the ms spent. */
    val study: String = "",
    val ms: Long = 0,
) {
    companion object {
        /** = KINDS in pipeline/userstate.py (ProgressSyncTest checks it). */
        val KINDS = listOf("review", "practice", "free", "speaking", "read", "progress", "save_word", "add_phrases", "delete_word", "grammar", "time")
    }
}

@Serializable
data class WebCard(
    val key: String,
    val word: String,
    val lemma: String = "",
    val ru: String = "",
    val grammar: String = "",
    val sentence: String = "",
    val sentenceRu: String = "",
    val bookId: String = "",
    val examples: List<WordExample> = emptyList(),
) {
    fun toSavedWord(at: Long) = SavedWord(
        key = wordKey(key), word = word, lemma = lemma.ifBlank { word }, ru = ru, grammar = grammar,
        sentence = sentence, sentenceRu = sentenceRu, bookId = bookId, createdAt = at, due = at,
        examples = examples,
    )
}

@Serializable
data class WebPhrase(val id: String = "", val es: String, val ru: String = "")

package app.lectura.review

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectura.LecturaApp
import app.lectura.data.MAX_STAGE
import app.lectura.data.Memory
import app.lectura.data.SavedWord
import app.lectura.data.Srs
import app.lectura.model.ReplyItem
import app.lectura.playback.speakEs
import app.lectura.speech.SpeechInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** Сессия «Повторение»: очередь слов/фраз и диалогов, выбор упражнений, запись результатов. */
class ReviewViewModel(private val app: LecturaApp) : ViewModel() {
    private val player get() = app.player

    var loaded by mutableStateOf(false)
        private set
    var started by mutableStateOf(false)
        private set
    var nextDue by mutableStateOf<Long?>(null)
        private set

    /** Слова и фразы, которые пора повторить (на экране настройки). */
    var due by mutableStateOf<List<SavedWord>>(emptyList())
        private set
    /** Сколько ещё ждёт повторения после подхода (0 — всё повторено). */
    var dueLeft by mutableStateOf(0)
        private set
    var dialogsAvailable by mutableStateOf(0)
        private set
    var speechAvailable by mutableStateOf(false)
        private set

    /** Все слова и фразы словаря (для практики и «памяти словаря»). */
    var allWords by mutableStateOf<List<SavedWord>>(emptyList())
        private set

    /** Текущая сессия — дополнительная практика (вне расписания). */
    var practice by mutableStateOf(false)
        private set

    /** Открыт экран параметров дополнительной практики (когда плановых нет или подход закончен). */
    var practiceSetup by mutableStateOf(false)
        private set

    fun openPracticeSetup() { practiceSetup = true }
    fun closePracticeSetup() { practiceSetup = false }

    // Настройки
    var mode by mutableStateOf(ReviewMode.of(app.prefs.reviewMode))
    var items by mutableStateOf(ReviewItems.of(app.prefs.reviewItems))
    var direction by mutableStateOf(Direction.of(app.prefs.reviewDirection))
    var autoWord by mutableStateOf(app.prefs.reviewAutoWord)
    var autoExample by mutableStateOf(app.prefs.reviewAutoExample)

    // Сессия
    private val queue = mutableStateListOf<Entry>()
    var current by mutableStateOf<Task?>(null)
        private set

    /** Ответ на текущее автоматически проверяемое упражнение (null — ещё не ответили). */
    var answer by mutableStateOf<Answer?>(null)
        private set
    val results = mutableStateListOf<ExerciseResult>()

    val remaining: Int get() = queue.size + if (current != null && answer == null) 1 else 0
    val progress: Float
        get() {
            val total = results.size + remaining
            return if (total == 0) 1f else results.size.toFloat() / total
        }

    private var pool = Pool.EMPTY
    private lateinit var builder: ExerciseBuilder
    private var lastType: ExerciseType? = null
    private var nextId = 0

    /** Последнее записанное в БД состояние слова (для повторов внутри сессии). */
    private val latest = HashMap<Long, SavedWord>()

    /** Записи в БД идут строго по очереди. */
    private var writeJob: Job? = null

    init {
        // «Проверить перевод»: a fix arrives in the background — the cards of this session show it at once.
        viewModelScope.launch { app.wordChecks.changed.collect(::onTranslationChanged) }
    }

    /** Swap the translation of [card] in the session's copies (queue, the current card, the last written state). */
    private fun onTranslationChanged(card: SavedWord) {
        fun SavedWord.fixed() = if (key == card.key) copy(ru = card.ru) else this
        for (i in queue.indices) {
            val e = queue[i]
            if (e is Entry.Word && e.word.key == card.key) queue[i] = e.copy(word = e.word.fixed())
        }
        latest.replaceAll { _, w -> w.fixed() }
        val task = current ?: return
        val entry = (task.entry as? Entry.Word)?.let { it.copy(word = it.word.fixed()) } ?: task.entry
        val ex = (task.exercise as? Exercise.Flash)?.let { it.copy(word = it.word.fixed()) } ?: task.exercise
        if (entry != task.entry || ex != task.exercise) current = task.copy(entry = entry, exercise = ex)
    }

    fun load() = viewModelScope.launch {
        loaded = false
        started = false
        practiceSetup = false
        current = null
        answer = null
        queue.clear()
        results.clear()
        latest.clear()
        val now = System.currentTimeMillis()
        val words = app.db.words()
        due = words.due(now).shuffled()
        nextDue = words.nextDue(now)
        speechAvailable = runCatching { SpeechInput(app).isAvailable() }.getOrDefault(false)
        val items = words.allOnce()
        allWords = items
        // Материал из книг: варианты ответов и диалоги из пройденных глав.
        pool = runCatching { loadBookMaterial(items) }
            .onFailure { Log.w("Review", "book material", it) }
            .getOrDefault(Pool(items, emptyList(), emptyList()))
        dialogsAvailable = pool.replies.size
        loaded = true
    }

    private suspend fun loadBookMaterial(items: List<SavedWord>): Pool = withContext(Dispatchers.IO) {
        val repo = app.books
        repo.refresh()
        val reached = app.db.progress().allOnce().associate { it.bookId to it.chapter }
        val tokens = LinkedHashMap<String, BookToken>()
        val replies = ArrayList<ReplyItem>()
        for (info in repo.books.value) {
            val book = runCatching { repo.load(info.id) }.getOrNull() ?: continue
            book.chapters.forEachIndexed { i, ch ->
                for (s in ch.sentences) for (t in s.tokens) {
                    val ru = t.ru ?: continue
                    val g = t.g ?: continue
                    if (!t.isWord || ru.isBlank()) continue
                    val form = TextMatch.plainForm(t.t, t.l)
                    tokens.getOrPut(form.lowercase()) { BookToken(form, ru, g) }
                }
                val upTo = reached[book.id]
                if (upTo != null && i <= upTo) {
                    replies += ch.replies.filter { it.options.size >= 2 && it.answer in it.options.indices }
                }
            }
        }
        val phrases = runCatching { app.phrasebook.all() }.getOrDefault(emptyList())
            .flatMap { b -> b.themes.flatMap { it.phrases } }.associateBy { it.id }
        Pool(items, tokens.values.toList(), replies, phrases)
    }

    /** Подход: не больше [SessionBatch.SIZE] слов и фраз. */
    fun start() = begin(SessionBatch.pick(due.filter(items::accepts)), isPractice = false)

    /** Planned items of the chosen kind ([items]). */
    val dueChosen: List<SavedWord> get() = due.filter(items::accepts)

    /** «Ещё подход»: дождаться записи ответов и взять следующие слова из плановых. */
    fun continueReview() = viewModelScope.launch {
        writeJob?.join()
        val now = System.currentTimeMillis()
        due = app.db.words().due(now).shuffled()
        nextDue = app.db.words().nextDue(now)
        val chosen = due.filter(items::accepts)
        if (chosen.isNotEmpty()) begin(SessionBatch.pick(chosen), isPractice = false)
    }

    /** Сколько слов можно взять в дополнительную практику прямо сейчас. */
    val practiceAvailable: Int
        get() = practiceCount(items)

    /** How many items of [kind] extra practice could take now. */
    fun practiceCount(kind: ReviewItems): Int {
        val now = System.currentTimeMillis()
        return allWords.count { it.due > now && kind.accepts(it) }.coerceAtMost(PRACTICE_SIZE)
    }

    /** Дополнительная практика: слова, которые пора бы освежить, хотя по плану ещё рано. */
    fun startPractice() = viewModelScope.launch {
        practiceSetup = false
        writeJob?.join()
        val fresh = app.db.words().allOnce()
        allWords = fresh
        begin(Memory.pickForPractice(fresh.filter(items::accepts), PRACTICE_SIZE), isPractice = true)
    }

    private fun begin(items: List<SavedWord>, isPractice: Boolean) {
        practice = isPractice
        dueLeft = 0
        app.prefs.reviewMode = mode.key
        app.prefs.reviewItems = this.items.key
        app.prefs.reviewDirection = direction.key
        app.prefs.reviewAutoWord = autoWord
        app.prefs.reviewAutoExample = autoExample
        builder = ExerciseBuilder(pool, speechAvailable, direction)
        lastType = null
        queue.clear()
        queue.addAll(items.map { Entry.Word(it) })
        if (mode == ReviewMode.MIXED && queue.isNotEmpty()) {
            pool.replies.shuffled().take(MAX_DIALOGS).forEach { r ->
                queue.add(Random.nextInt(1, queue.size + 1), Entry.Dialog(r))
            }
        }
        results.clear()
        started = true
        advance()
    }

    private fun advance() {
        answer = null
        val e = queue.removeFirstOrNull()
        if (e == null) {
            current = null
            viewModelScope.launch {
                writeJob?.join()
                val now = System.currentTimeMillis()
                dueLeft = if (practice) 0 else app.db.words().due(now).count(items::accepts)
                nextDue = app.db.words().nextDue(now)
                allWords = app.db.words().allOnce()
                runCatching { app.userData.snapshotMemory() }
                app.progressSync.request(force = true) // the web version sees this session at once
            }
            return
        }
        val ex = when (e) {
            is Entry.Word -> builder.forWord(e.word, lastType, e.avoid, cardsOnly = mode == ReviewMode.CARDS, front = e.spanishFront)
            is Entry.Dialog -> builder.forReply(e.reply)
        }
        lastType = ex.type
        current = Task(nextId++, e, ex)
        prefetchImages(e)
    }

    /** Картинки к текущему и следующим 5 словам — в фоне, чтобы карточка открывалась сразу с картинкой. */
    private fun prefetchImages(current: Entry) {
        val next = (listOf(current) + queue.take(PREFETCH)).filterIsInstance<Entry.Word>()
            .map { it.word }.filterNot { it.isPhrase }
            .map { it.lemma.ifBlank { it.word } to it.ru }
        app.wordImages.prefetch(next)
    }

    /** Кнопка «Дальше»: сразу обрываем диктора и показываем следующее. */
    fun next() {
        player.stopSpeech()
        advance()
    }

    /** Итог автоматически проверяемого упражнения. */
    fun submit(a: Answer) {
        val task = current ?: return
        if (answer != null) return
        player.stopSpeech()
        answer = a
        results += ExerciseResult(task.exercise.type, a.outcome.correct)
        when (val ex = task.exercise) {
            is Exercise.ForWord -> record(ex, a.outcome.grade, a.outcome.stageDelta)
            is Exercise.DialogReply -> write { app.userData.recordFreeExercise(a.outcome.correct) }
        }
        speakFeedback(task.exercise)
    }

    /** Оценка карточки кнопкой: записываем и сразу переходим дальше. */
    fun gradeFlash(g: Int) {
        val task = current ?: return
        val ex = task.exercise as? Exercise.Flash ?: return
        player.stopSpeech()
        results += ExerciseResult(ExerciseType.FLASH, g >= Srs.HARD)
        val delta = when (g) {
            Srs.AGAIN -> -1
            Srs.HARD -> 0
            else -> +1
        }
        record(ex, g, delta)
        advance()
    }

    private fun record(ex: Exercise.ForWord, grade: Int, delta: Int) {
        val w = ex.word
        if (practice) {
            write { latest[w.id] = app.userData.recordPractice(latest[w.id] ?: w, correct = grade >= Srs.HARD) }
        } else {
            write { latest[w.id] = app.userData.recordReview(latest[w.id] ?: w, grade, delta) }
        }
        if (grade == Srs.AGAIN) {
            // Вернётся через несколько упражнений и другим типом. Копия — как её запишет recordReview.
            val again = Srs.schedule(w, grade).copy(stage = (w.stage + delta).coerceIn(0, MAX_STAGE))
            val avoid = if (mode == ReviewMode.CARDS) null else ex.type
            // Проваленная карточка возвращается той же стороной: ошибку в RU→ES не «закрыть» ответом ES→RU.
            val front = (ex as? Exercise.Flash)?.spanishFront
            queue.add(minOf(queue.size, REQUEUE_GAP + Random.nextInt(3)), Entry.Word(again, avoid, front))
        }
    }

    private fun write(block: suspend () -> Unit) {
        val prev = writeJob
        writeJob = viewModelScope.launch {
            prev?.join()
            runCatching { block() }.onFailure { Log.e("Review", "save failed", it) }
        }
    }

    // ------------------------------------------------------------ озвучка
    // Правило: только испанский и только в момент, когда он появляется на экране.

    /** Упражнение только что показано. */
    fun onAppear(task: Task) {
        when (val ex = task.exercise) {
            is Exercise.Flash -> if (ex.spanishFront) speakWord(ex.word)
            is Exercise.ListenChoice -> speakEs(ex.word.word, ex.word.ref)
            is Exercise.ListenRepeat -> speakEs(ex.word.word, ex.word.ref)
            is Exercise.DialogReply -> player.speakOnce(ex.reply.prompt)
            // Предложение с пропуском: читаем его, на месте пропуска — пауза.
            is Exercise.ClozeChoice -> if (autoWord || autoExample) speakCloze(ex.cloze)
            is Exercise.ClozeInput -> if (autoWord || autoExample) speakCloze(ex.cloze)
            else -> Unit // испанский ответ появится только после ответа
        }
    }

    /** Карточку перевернули: если спереди был русский, испанский появился только сейчас. */
    fun onFlashRevealed(ex: Exercise.Flash) {
        if (!ex.spanishFront) speakWord(ex.word)
    }

    /** В «Сказать вслух» после неудачной попытки показали правильный ответ. */
    fun onAnswerShown(ex: Exercise.ForWord) {
        answerSpokenFor = current?.id
        if (autoWord) speakEs(ex.answerEs, ex.word.ref)
    }

    /** Задание, для которого ответ уже был показан (и озвучен) до окончательной оценки. */
    private var answerSpokenFor: Int? = null

    private fun speakFeedback(ex: Exercise) {
        if (answerSpokenFor != null && answerSpokenFor == current?.id) return
        when (ex) {
            is Exercise.BuildSentence -> if (autoWord || autoExample) player.speakOnce(ex.word.sentence)
            is Exercise.DialogReply -> if (autoWord) player.speakOnce(ex.answerEs)
            is Exercise.PatternSay -> if (autoWord) speakEs(ex.variantEs, ex.word.ref)
            is Exercise.ForWord -> speakWord(ex.word)
        }
    }

    fun speakCloze(c: Cloze) = player.speakWithPauses(listOf(c.before, c.after))

    private fun speakWord(w: SavedWord) {
        // Фраза разговорника — голосом диктора (пример у неё совпадает с самой фразой).
        if (w.ref.isNotBlank() && app.phrasebook.clipFor(w.ref, w.word) != null) {
            if (autoWord) speakEs(w.word, w.ref)
            return
        }
        player.speakSequence(
            listOfNotNull(
                w.word.takeIf { autoWord },
                w.sentence.takeIf { autoExample && it.isNotBlank() },
            ),
        )
    }

    override fun onCleared() {
        player.stopSpeech()
    }

    companion object {
        private const val PREFETCH = 5
        const val MAX_DIALOGS = 3
        const val PRACTICE_SIZE = 15
        private const val REQUEUE_GAP = 3
    }
}

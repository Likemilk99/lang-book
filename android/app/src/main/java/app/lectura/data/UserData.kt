package app.lectura.data

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.room.withTransaction
import app.lectura.R
import app.lectura.str
import app.lectura.BuildConfig import app.lectura.model.Phrase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppVersion {
    val code: Int = BuildConfig.VERSION_CODE
    val name: String = BuildConfig.VERSION_NAME

    /** 10203 -> "1.2.3" */
    fun nameOf(code: Int): String =
        if (code <= 0) "?" else "${code / 10000}.${code / 100 % 100}.${code % 100}"
}

object MetaKeys {
    const val FIRST_VERSION = "firstVersion"
    const val LAST_LAUNCH_VERSION = "lastLaunchVersion"
    const val LAST_SAVE_VERSION = "lastSaveVersion"
    const val LAST_SAVE_AT = "lastSaveAt"
    /** The last op of the web version applied here (ProgressSync); set in the same transaction as the ops. */
    const val WEB_OPS_APPLIED = "webOpsApplied"
    /** A safety copy was made before the first ops from the web version were applied. */
    const val WEB_SYNC_BACKUP = "webSyncBackup"
}

/**
 * Все записи пользовательских данных идут через этот класс:
 * каждая запись помечается versionCode приложения, а в meta обновляется «последнее сохранение».
 *
 * `at` (ms): when it happened. The phone's own writes use «now»; actions done in the web version are applied later
 * ([ProgressSync]) with their own time, so a review from yesterday is scheduled from yesterday and counted in
 * yesterday's stats.
 */
class UserData(
    private val context: Context,
    private val db: AppDatabase,
    private val lexicon: LexiconRepository? = null,
) {

    suspend fun saveProgress(bookId: String, chapter: Int, sentence: Int, at: Long = System.currentTimeMillis()) = db.withTransaction {
        db.progress().put(Progress(bookId, chapter, sentence, at, AppVersion.code))
        stamp()
    }

    suspend fun addWord(word: SavedWord) = db.withTransaction {
        val id = db.words().insert(word.copy(appVersion = AppVersion.code))
        if (id > 0) bumpStats { it.copy(newWords = it.newWords + 1) }
        stamp()
    }

    /**
     * Слово из книги → в словарь. Одна карточка на начальную форму: если карточка уже есть
     * (сохранили hablo, теперь hablamos), к ней добавляется пример, новая не создаётся.
     * [known] — «Знаю»: карточка сразу на средней ступени (см. [markKnown]).
     */
    suspend fun saveWord(card: SavedWord, known: Boolean = false, at: Long = System.currentTimeMillis()): SaveResult = db.withTransaction {
        val now = at
        val existing = db.words().byKey(card.key)
        val result = when {
            existing == null -> {
                val w = (if (known) knownCopy(card, null, now) else card).copy(appVersion = AppVersion.code)
                db.words().insert(w)
                if (!known) bumpStats(at) { it.copy(newWords = it.newWords + 1) }
                SaveResult.ADDED
            }
            existing.isPhrase -> SaveResult.ALREADY
            else -> {
                val withExamples = card.examples.fold(existing) { w, ex -> w.plusExample(ex) ?: w }
                val added = withExamples !== existing
                val upd = if (known) knownCopy(withExamples, existing, now) else withExamples
                if (upd != existing) db.words().update(upd.copy(appVersion = AppVersion.code))
                if (added) SaveResult.EXAMPLE_ADDED else SaveResult.ALREADY
            }
        }
        stamp()
        result
    }

    /**
     * Склеить карточки одного слова (hablo, hablamos → hablar) — см. [WordCards.consolidate].
     * Возвращает число удалённых дублей.
     */
    suspend fun consolidateWords(): Int = db.withTransaction {
        val fixed = db.wordChecks().fixedKeys().toSet()
        val plan = WordCards.consolidate(db.words().allOnce(), lexicon?.get() ?: Lexicon.EMPTY, fixed)
        if (plan.isEmpty) return@withTransaction 0
        plan.delete.forEach { db.words().delete(it) }
        // Сначала временные ключи: новый ключ одной карточки может быть старым ключом другой.
        plan.update.forEach { db.words().update(it.copy(key = "\u0000${it.id}")) }
        plan.update.forEach { db.words().update(it) }
        stamp()
        Log.i("UserData", "consolidated words: ${plan.update.size} updated, ${plan.delete.size} merged")
        plan.delete.size
    }

    /**
     * Фразы из разговорника → в повторение. Если такая фраза уже сохранена (например, из книги),
     * к ней только привязывается разговорник (шаблон и озвучка). Возвращает число новых фраз.
     */
    suspend fun addPhrases(
        phrases: List<Phrase>,
        label: String = "разговорник",
        at: Long = System.currentTimeMillis(),
    ): Int = db.withTransaction {
        val now = at
        var added = 0
        phrases.forEachIndexed { i, p ->
            val key = p.es.lowercase().trim()
            val existing = db.words().byKey(key)
            if (existing != null) {
                if (existing.ref.isBlank()) db.words().update(existing.copy(ref = p.id, appVersion = AppVersion.code))
                return@forEachIndexed
            }
            // createdAt по порядку — в повторение новые фразы приходят в порядке разговорника.
            val w = SavedWord(
                key = key, word = p.es, lemma = p.es, ru = p.ru, grammar = label,
                sentence = p.es, sentenceRu = p.ru, bookId = PhrasebookRepository.BOOK_ID,
                createdAt = now + i, due = now, kind = SavedWord.KIND_PHRASE, ref = p.id,
                appVersion = AppVersion.code,
            )
            if (db.words().insert(w) > 0) added++
        }
        if (added > 0) bumpStats(at) { it.copy(newWords = it.newWords + added) }
        stamp()
        added
    }

    suspend fun updateWord(word: SavedWord) = db.withTransaction {
        db.words().update(word.copy(appVersion = AppVersion.code))
        stamp()
    }

    /**
     * Результат упражнения по слову/фразе: обновляет интервал (SM-2), ступень лестницы и статистику дня.
     * @param grade оценка Srs.AGAIN..Srs.EASY
     * @param stageDelta +1 за верный ответ в «объективном» упражнении, -1 за ошибку, 0 — без изменения
     * @return обновлённая запись
     */
    suspend fun recordReview(word: SavedWord, grade: Int, stageDelta: Int = 0, at: Long = System.currentTimeMillis()): SavedWord {
        val upd = Srs.schedule(word, grade, at).let {
            it.copy(
                stage = (it.stage + stageDelta).coerceIn(0, MAX_STAGE),
                appVersion = AppVersion.code,
                lastReviewed = at,
            )
        }
        return db.withTransaction {
            val saved = withStoredRu(upd)
            db.words().update(saved)
            bumpStats(at) { it.copy(reviews = it.reviews + 1, correct = it.correct + if (grade >= Srs.HARD) 1 else 0) }
            stamp()
            saved
        }
    }

    /**
     * A review session holds copies of its cards; the translation may have been fixed meanwhile
     * («Проверить перевод» answers in the background). The stored translation wins over the copy's.
     */
    private suspend fun withStoredRu(w: SavedWord): SavedWord {
        val ru = db.words().byKey(w.key)?.ru ?: return w
        return if (ru == w.ru) w else w.copy(ru = ru)
    }

    /**
     * Дополнительная практика (слово ещё не пора повторять по плану).
     * Верно — расписание не трогаем (повтор «раньше срока» не доказывает долгую память), только отмечаем,
     * что слово вспоминали. Ошибка — слово забыто: возвращаем его в обычное повторение (как «Снова»).
     */
    suspend fun recordPractice(word: SavedWord, correct: Boolean, at: Long = System.currentTimeMillis()): SavedWord {
        val now = at
        val upd = if (correct) {
            word.copy(lastReviewed = now, practiceCount = word.practiceCount + 1, appVersion = AppVersion.code)
        } else {
            Srs.schedule(word, Srs.AGAIN, now).copy(
                stage = (word.stage - 1).coerceAtLeast(0),
                lastReviewed = now,
                practiceCount = word.practiceCount + 1,
                appVersion = AppVersion.code,
            )
        }
        return db.withTransaction {
            val saved = withStoredRu(upd)
            db.words().update(saved)
            bumpStats(at) { it.copy(practice = it.practice + 1, correct = it.correct + if (correct) 1 else 0, reviews = it.reviews + 1) }
            stamp()
            saved
        }
    }

    /** Записать в статистику дня текущее состояние памяти словаря (для графика). */
    suspend fun snapshotMemory() = withContext(Dispatchers.IO) {
        val words = db.words().allOnce()
        if (words.isEmpty()) return@withContext
        val sum = Memory.summarize(words)
        bumpStats {
            it.copy(
                memoryPct = sum.nowPct,
                strongWords = sum.byLevel[Memory.Level.STRONG] ?: 0,
                totalWords = sum.total,
            )
        }
    }

    /**
     * «Я это слово знаю»: сохраняем сразу на средней ступени — оно не считается новым,
     * попадает в практику, а повтор по плану — через неделю.
     */
    suspend fun markKnown(word: SavedWord, at: Long = System.currentTimeMillis()): Unit = db.withTransaction {
        val now = at
        val existing = db.words().byKey(word.key)
        val known = knownCopy(existing ?: word, existing, now).copy(appVersion = AppVersion.code)
        if (existing == null) db.words().insert(known) else db.words().update(known)
        stamp()
    }

    private fun knownCopy(w: SavedWord, existing: SavedWord?, now: Long) = w.copy(
        stage = maxOf(existing?.stage ?: 0, KNOWN_STAGE),
        intervalDays = maxOf(existing?.intervalDays ?: 0, KNOWN_INTERVAL_DAYS),
        reps = maxOf(existing?.reps ?: 0, 2),
        due = maxOf(existing?.due ?: 0, now + KNOWN_INTERVAL_DAYS * 24L * 60 * 60 * 1000),
        lastReviewed = now,
    )

    /**
     * Итог сессии по грамматической теме. ≥ 80% — тема закрепляется (ступень +1, интервал растёт),
     * 60–79% — без изменения, < 60% — ступень −1 и тема снова «пора повторить».
     * [at] — when the session ended (a session from the web version is applied later with its own time).
     */
    suspend fun recordGrammarSession(
        topicId: String,
        level: String,
        correct: Int,
        total: Int,
        shownIds: List<String>,
        at: Long = System.currentTimeMillis(),
    ): GrammarProgress = db.withTransaction {
        val upd = grammarSessionResult(db.grammar().get(topicId), topicId, level, correct, total, shownIds, at)
        db.grammar().put(upd)
        bumpStats(at) { it.copy(reviews = it.reviews + total, correct = it.correct + correct) }
        stamp()
        upd
    }

    /** Time spent studying ([StudyTimer]): added to the day's and kind's total. */
    suspend fun addStudyTime(day: String, kind: String, ms: Long) {
        if (ms <= 0) return
        db.withTransaction {
            val cur = db.studyTime().get(day, kind)
            db.studyTime().put(StudyTime(day, kind, (cur?.ms ?: 0) + ms))
        }
    }

    /** «Сбросить статистику» on the statistics screen: only the study time; words and progress stay. */
    suspend fun resetStudyTime() = db.withTransaction {
        db.studyTime().deleteAll()
        stamp()
    }

    /** Результат упражнения главы (лучший процент сохраняется). */
    suspend fun recordChapterActivity(bookId: String, chapter: Int, kind: String, percent: Int) = db.withTransaction {
        val cur = db.activity().get(bookId, chapter, kind)
        db.activity().put(
            ChapterActivity(
                bookId, chapter, kind,
                best = maxOf(cur?.best ?: 0, percent.coerceIn(0, 100)),
                count = (cur?.count ?: 0) + 1,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        stamp()
    }

    /** Упражнение без привязки к слову (ответ в диалоге, вопрос по главе). */
    /** «Обо мне»: новый ответ на вопрос [ref] заменяет прежний (и ждёт перевода на Mac). */
    suspend fun setAbout(ref: String, ru: String) = db.withTransaction {
        db.inbox().deleteRef(InboxItem.ABOUT, ref)
        if (ru.isNotBlank()) {
            db.inbox().insert(InboxItem(kind = InboxItem.ABOUT, ref = ref, ru = ru.trim(), createdAt = System.currentTimeMillis()))
        }
        stamp()
    }

    /** «Входящие»: «как сказать …» — ждёт перевода на Mac. */
    suspend fun addInbox(ru: String) = db.withTransaction {
        db.inbox().insert(InboxItem(kind = InboxItem.PHRASE, ru = ru.trim(), createdAt = System.currentTimeMillis()))
        stamp()
    }

    suspend fun deleteInbox(id: Long) = db.withTransaction {
        db.inbox().delete(id)
        stamp()
    }

    /** Перевод пришёл: отметить записи готовыми. */
    suspend fun markInboxDone(ids: Collection<Long>) = db.withTransaction {
        val now = System.currentTimeMillis()
        db.inbox().allOnce().filter { it.id in ids && it.pending }.forEach {
            db.inbox().update(it.copy(status = InboxItem.DONE, doneAt = now))
        }
        stamp()
    }

    // ------------------------------------------------------------ «Проверить перевод» (docs/review.md)

    /** Send the card's translation to the Mac for checking (it waits here until the Mac is reachable). */
    suspend fun requestCheck(card: SavedWord, at: Long = System.currentTimeMillis()) = db.withTransaction {
        db.wordChecks().put(WordCheck(key = card.key, sentRu = card.ru, requestedAt = at))
        stamp()
    }

    /** Cancel a check that hasn't come back yet. */
    suspend fun cancelCheck(key: String) = db.withTransaction {
        if (db.wordChecks().get(key)?.status == WordCheck.PENDING) db.wordChecks().delete(key)
        stamp()
    }

    /**
     * The Mac answered for [key] about the translation [sentRu]. Applies only while the check is pending and the card
     * still has that translation. A fix replaces the card's translation; «wrong» also brings the card back into
     * review now, one step lower: it was learnt with a wrong meaning. Returns the fixed card, or null.
     */
    suspend fun applyCheck(
        key: String,
        sentRu: String,
        verdict: String,
        newRu: String,
        note: String,
        at: Long = System.currentTimeMillis(),
    ): SavedWord? = db.withTransaction {
        val check = db.wordChecks().get(key)?.takeIf { it.status == WordCheck.PENDING && it.sentRu == sentRu }
            ?: return@withTransaction null
        val card = db.words().byKey(key)
        if (card == null) {
            db.wordChecks().delete(key)
            return@withTransaction null
        }
        val fresh = newRu.trim()
        val fixed = when {
            card.ru != sentRu -> {
                db.wordChecks().put(check.copy(status = WordCheck.ERROR, error = WordChecks.CHANGED_ERROR, doneAt = at))
                null
            }
            verdict == WordCheck.OK || fresh.isEmpty() || fresh == card.ru -> {
                db.wordChecks().put(check.copy(status = WordCheck.OK, verdict = WordCheck.OK, newRu = card.ru, error = "", doneAt = at))
                null
            }
            else -> {
                val wrong = verdict == WordCheck.WRONG
                val upd = card.copy(
                    ru = fresh,
                    due = if (wrong) minOf(card.due, at) else card.due,
                    stage = if (wrong) (card.stage - 1).coerceAtLeast(0) else card.stage,
                    appVersion = AppVersion.code,
                )
                db.words().update(upd)
                db.wordChecks().put(
                    check.copy(
                        status = WordCheck.FIXED, verdict = verdict, oldRu = card.ru, newRu = fresh,
                        note = note.trim(), error = "", doneAt = at,
                    ),
                )
                upd
            }
        }
        stamp()
        fixed
    }

    /** The Mac couldn't check (the model failed): the check can be repeated. */
    suspend fun failCheck(key: String, sentRu: String, error: String, at: Long = System.currentTimeMillis()) = db.withTransaction {
        val check = db.wordChecks().get(key)?.takeIf { it.status == WordCheck.PENDING && it.sentRu == sentRu }
            ?: return@withTransaction
        db.wordChecks().put(check.copy(status = WordCheck.ERROR, error = error.take(200), doneAt = at))
        stamp()
    }

    /**
     * «Вернуть как было» ([undo] = true) or «Применить снова» after it. Only the translation changes back;
     * the schedule stays. Returns the changed card, or null.
     */
    suspend fun revertCheck(key: String, undo: Boolean): SavedWord? = db.withTransaction {
        val check = db.wordChecks().get(key) ?: return@withTransaction null
        val want = if (undo) WordCheck.FIXED else WordCheck.REVERTED
        if (check.status != want) return@withTransaction null
        val card = db.words().byKey(key) ?: return@withTransaction null
        val upd = card.copy(ru = if (undo) check.oldRu else check.newRu, appVersion = AppVersion.code)
        db.words().update(upd)
        db.wordChecks().put(check.copy(status = if (undo) WordCheck.REVERTED else WordCheck.FIXED))
        stamp()
        upd
    }

    /** Шаг сценария пройден с результатом [percent]; храним лучший. */
    suspend fun recordScenarioStep(scenarioId: String, step: String, percent: Int) = db.withTransaction {
        val cur = db.scenarios().get(scenarioId, step)
        db.scenarios().put(
            ScenarioProgress(
                scenarioId, step, maxOf(cur?.best ?: 0, percent.coerceIn(0, 100)), (cur?.count ?: 0) + 1,
                System.currentTimeMillis(),
            ),
        )
        stamp()
    }

    suspend fun recordFreeExercise(correct: Boolean, at: Long = System.currentTimeMillis()) = db.withTransaction {
        bumpStats(at) { it.copy(reviews = it.reviews + 1, correct = it.correct + if (correct) 1 else 0) }
        stamp()
    }

    suspend fun recordSpeaking(at: Long = System.currentTimeMillis()) = db.withTransaction {
        bumpStats(at) { it.copy(speaking = it.speaking + 1) }
        stamp()
    }

    suspend fun recordSentenceRead(at: Long = System.currentTimeMillis(), n: Int = 1) =
        bumpStats(at) { it.copy(sentencesRead = it.sentencesRead + n) }

    /** Remove a card («Убрать» in the web version; the app's own screens still delete directly). */
    suspend fun deleteWord(key: String) = db.withTransaction {
        db.words().deleteKey(key)
        stamp()
    }

    private suspend fun bumpStats(at: Long = System.currentTimeMillis(), change: (DailyStats) -> DailyStats) {
        val day = dayOf(at)
        db.stats().put(change(db.stats().get(day) ?: DailyStats(day)))
    }

    private suspend fun stamp() {
        db.meta().put(
            AppMeta(MetaKeys.LAST_SAVE_VERSION, AppVersion.code.toString()),
            AppMeta(MetaKeys.LAST_SAVE_AT, System.currentTimeMillis().toString()),
        )
    }

    /**
     * Вызывается при каждом запуске. Структурные миграции делает Room при открытии БД,
     * здесь — шаги «по данным» при переходе между версиями приложения.
     */
    suspend fun onAppStart() = withContext(Dispatchers.IO) {
        val meta = db.meta()
        val last = meta.get(MetaKeys.LAST_LAUNCH_VERSION)?.toIntOrNull()
        if (meta.get(MetaKeys.FIRST_VERSION) == null) {
            // Данные без meta появились до 0.2.0 (в 0.1.0 таблицы meta не было).
            val hadData = db.words().count() > 0 || db.progress().allOnce().isNotEmpty()
            meta.put(AppMeta(MetaKeys.FIRST_VERSION, (if (hadData) 100 else AppVersion.code).toString()))
        }
        val from = last ?: 0
        if (from < AppVersion.code) {
            Log.i("UserData", "upgrade data from ${AppVersion.nameOf(from)} to ${AppVersion.name}")
            // Здесь добавлять шаги вида: if (from < 30000) { ... }
            if (from < 1400) {
                // 0.14.0: одна карточка на слово — склеиваем hablo / hablamos → hablar.
                // Перед изменением данных — копия в Android/data/app.lectura/files/ (на всякий случай).
                if (db.words().count() > 0) {
                    runCatching {
                        val dir = context.getExternalFilesDir(null) ?: context.filesDir
                        exportTo(Uri.fromFile(java.io.File(dir, "backup-before-0.14.json")))
                    }.onFailure { Log.w("UserData", "safety backup failed", it) }
                }
                consolidateWords()
            } else {
                // Every update: card translations follow the fixed dictionary (vocab_fixes.json),
                // e.g. rico «вкусный» → «богатый; вкусный (о еде)». Idempotent; schedules are kept.
                runCatching { consolidateWords() }.onFailure { Log.w("UserData", "consolidate on upgrade", it) }
            }
        }
        meta.put(AppMeta(MetaKeys.LAST_LAUNCH_VERSION, AppVersion.code.toString()))
        snapshotMemory()
    }

    suspend fun info(): DataInfo = withContext(Dispatchers.IO) {
        val m = db.meta()
        DataInfo(
            appVersion = AppVersion.name,
            firstVersion = m.get(MetaKeys.FIRST_VERSION)?.toIntOrNull() ?: 0,
            lastSaveVersion = m.get(MetaKeys.LAST_SAVE_VERSION)?.toIntOrNull() ?: 0,
            lastSaveAt = m.get(MetaKeys.LAST_SAVE_AT)?.toLongOrNull() ?: 0,
            words = db.words().count(),
            books = db.progress().allOnce().size,
            dbVersion = db.openHelper.readableDatabase.version,
        )
    }

    // ------------------------------------------------------------ резервная копия

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    suspend fun exportTo(uri: Uri): Int = withContext(Dispatchers.IO) {
        val backup = backup()
        context.contentResolver.openOutputStream(uri, "wt")!!.use {
            it.write(json.encodeToString(Backup.serializer(), backup).toByteArray())
        }
        backup.words.size
    }

    /** All user data in the backup format (the file in «Данные», and the snapshot for the web version). */
    suspend fun backup(): Backup = withContext(Dispatchers.IO) {
        Backup(
            format = Backup.FORMAT,
            appVersionName = AppVersion.name,
            appVersionCode = AppVersion.code,
            exportedAt = System.currentTimeMillis(),
            progress = db.progress().allOnce().map {
                ProgressDto(it.bookId, it.chapter, it.sentence, it.updatedAt, it.appVersion)
            },
            words = db.words().allOnce().map {
                WordDto(
                    it.key, it.word, it.lemma, it.ru, it.grammar, it.sentence, it.sentenceRu, it.bookId,
                    it.createdAt, it.due, it.intervalDays, it.ease, it.reps, it.lapses, it.appVersion,
                    it.kind, it.stage, it.lastReviewed, it.practiceCount, it.ref, it.examples,
                )
            },
            grammar = db.grammar().allOnce().map {
                GrammarDto(
                    it.topicId, it.level, it.sessions, it.attempts, it.correct, it.lastPct, it.bestPct,
                    it.stage, it.due, it.intervalDays, it.lastPracticed, it.recentIds,
                )
            },
            activity = db.activity().allOnce().map {
                ActivityDto(it.bookId, it.chapter, it.kind, it.best, it.count, it.updatedAt)
            },
            scenarios = db.scenarios().allOnce().map {
                ScenarioDto(it.scenarioId, it.step, it.best, it.count, it.updatedAt)
            },
            inbox = db.inbox().allOnce().map { InboxDto(it.kind, it.ref, it.ru, it.createdAt, it.status, it.doneAt) },
            checks = db.wordChecks().allOnce().map {
                CheckDto(it.key, it.sentRu, it.status, it.verdict, it.oldRu, it.newRu, it.note, it.error, it.requestedAt, it.doneAt)
            },
            time = db.studyTime().allOnce().map { TimeDto(it.day, it.kind, it.ms) },
            stats = db.stats().allOnce().map {
                StatsDto(
                    it.day, it.reviews, it.correct, it.sentencesRead, it.speaking, it.newWords,
                    it.practice, it.memoryPct, it.strongWords, it.totalWords,
                )
            },
        )
    }

    /** Слияние: прогресс берётся более свежий, слова — добавляются те, которых нет. */
    suspend fun importFrom(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
        val b = json.decodeFromString(Backup.serializer(), text)
        require(b.format <= Backup.FORMAT) {
            str(R.string.data_backup_newer, b.appVersionName)
        }
        var words = 0
        var books = 0
        db.withTransaction {
            b.progress.forEach { p ->
                val cur = db.progress().get(p.bookId)
                if (cur == null || p.updatedAt > cur.updatedAt) {
                    db.progress().put(Progress(p.bookId, p.chapter, p.sentence, p.updatedAt, p.appVersion))
                    books++
                }
            }
            b.words.forEach { w ->
                if (db.words().byKey(w.key) == null) {
                    db.words().insert(
                        SavedWord(
                            key = w.key, word = w.word, lemma = w.lemma, ru = w.ru, grammar = w.grammar,
                            sentence = w.sentence, sentenceRu = w.sentenceRu, bookId = w.bookId,
                            createdAt = w.createdAt, due = w.due, intervalDays = w.intervalDays, ease = w.ease,
                            reps = w.reps, lapses = w.lapses, appVersion = w.appVersion,
                            kind = w.kind, stage = w.stage, lastReviewed = w.lastReviewed, practiceCount = w.practiceCount,
                            ref = w.ref, examples = w.examples,
                        ),
                    )
                    words++
                }
            }
            b.grammar.forEach { g ->
                val cur = db.grammar().get(g.topicId)
                if (cur == null || g.lastPracticed > cur.lastPracticed) {
                    db.grammar().put(
                        GrammarProgress(
                            g.topicId, g.level, g.sessions, g.attempts, g.correct, g.lastPct, g.bestPct,
                            g.stage, g.due, g.intervalDays, g.lastPracticed, g.recentIds,
                        ),
                    )
                }
            }
            b.activity.forEach { a ->
                val cur = db.activity().get(a.bookId, a.chapter, a.kind)
                if (cur == null || a.best > cur.best) {
                    db.activity().put(ChapterActivity(a.bookId, a.chapter, a.kind, a.best, a.count, a.updatedAt))
                }
            }
            b.scenarios.forEach { s ->
                val cur = db.scenarios().get(s.scenarioId, s.step)
                if (cur == null || s.best > cur.best) {
                    db.scenarios().put(ScenarioProgress(s.scenarioId, s.step, s.best, s.count, s.updatedAt))
                }
            }
            val have = db.inbox().allOnce().map { it.kind to it.ru }.toSet()
            b.inbox.filter { (it.kind to it.ru) !in have }.forEach {
                db.inbox().insert(InboxItem(kind = it.kind, ref = it.ref, ru = it.ru, createdAt = it.createdAt, status = InboxItem.PENDING))
            }
            // Checks: the card in the copy already has the fixed translation; the row keeps it fixed and undoable.
            b.checks.filter { db.wordChecks().get(it.key) == null }.forEach {
                db.wordChecks().put(
                    WordCheck(it.key, it.sentRu, it.status, it.verdict, it.oldRu, it.newRu, it.note, it.error, it.requestedAt, it.doneAt),
                )
            }
            b.time.forEach { t ->
                val cur = db.studyTime().get(t.day, t.kind)
                if (cur == null || t.ms > cur.ms) db.studyTime().put(StudyTime(t.day, t.kind, t.ms))
            }
            b.stats.forEach { st ->
                if (db.stats().get(st.day) == null) {
                    db.stats().put(
                        DailyStats(
                            st.day, st.reviews, st.correct, st.sentencesRead, st.speaking, st.newWords,
                            st.practice, st.memoryPct, st.strongWords, st.totalWords,
                        ),
                    )
                }
            }
            stamp()
        }
        // Слова из копии могли оказаться формами уже сохранённых (hablo из копии + hablar здесь).
        runCatching { consolidateWords() }.onFailure { Log.w("UserData", "consolidate after import", it) }
        ImportResult(words, books, b.appVersionName)
    }
}

data class DataInfo(
    val appVersion: String,
    val firstVersion: Int,
    val lastSaveVersion: Int,
    val lastSaveAt: Long,
    val words: Int,
    val books: Int,
    val dbVersion: Int,
)

enum class SaveResult {
    /** Новая карточка. */
    ADDED,

    /** Слово уже было — добавлен пример. */
    EXAMPLE_ADDED,

    /** Слово и этот пример уже есть. */
    ALREADY,
}

data class ImportResult(val words: Int, val books: Int, val fromVersion: String)

/**
 * Формат файла резервной копии. Правила совместимости:
 * новые поля — только с значениями по умолчанию; при несовместимом изменении — FORMAT + 1.
 */
@Serializable
data class Backup(
    val format: Int = FORMAT,
    val appVersionName: String = "",
    val appVersionCode: Int = 0,
    val exportedAt: Long = 0,
    val progress: List<ProgressDto> = emptyList(),
    val words: List<WordDto> = emptyList(),
    val stats: List<StatsDto> = emptyList(),
    val activity: List<ActivityDto> = emptyList(),
    val grammar: List<GrammarDto> = emptyList(),
    val scenarios: List<ScenarioDto> = emptyList(),
    val inbox: List<InboxDto> = emptyList(),
    /** «Проверить перевод» (since 0.17). */
    val checks: List<CheckDto> = emptyList(),
    /** Study time per day and kind (since 0.16.10). */
    val time: List<TimeDto> = emptyList(),
) {
    companion object {
        const val FORMAT = 1
    }
}

@Serializable
data class TimeDto(val day: String, val kind: String, val ms: Long = 0)

@Serializable
data class ProgressDto(
    val bookId: String,
    val chapter: Int = 0,
    val sentence: Int = 0,
    val updatedAt: Long = 0,
    val appVersion: Int = 0,
)

@Serializable
data class WordDto(
    val key: String,
    val word: String,
    val lemma: String = "",
    val ru: String = "",
    val grammar: String = "",
    val sentence: String = "",
    val sentenceRu: String = "",
    val bookId: String = "",
    val createdAt: Long = 0,
    val due: Long = 0,
    val intervalDays: Int = 0,
    val ease: Double = 2.5,
    val reps: Int = 0,
    val lapses: Int = 0,
    val appVersion: Int = 0,
    val kind: String = SavedWord.KIND_WORD,
    val stage: Int = 0,
    val lastReviewed: Long = 0,
    val practiceCount: Int = 0,
    val ref: String = "",
    /** С 0.14: примеры карточки слова (у старых копий нет — пример берётся из sentence). */
    val examples: List<WordExample> = emptyList(),
)

@Serializable
data class StatsDto(
    val day: String,
    val reviews: Int = 0,
    val correct: Int = 0,
    val sentencesRead: Int = 0,
    val speaking: Int = 0,
    val newWords: Int = 0,
    val practice: Int = 0,
    val memoryPct: Int = -1,
    val strongWords: Int = 0,
    val totalWords: Int = 0,
)

@Serializable
data class GrammarDto(
    val topicId: String,
    val level: String = "",
    val sessions: Int = 0,
    val attempts: Int = 0,
    val correct: Int = 0,
    val lastPct: Int = 0,
    val bestPct: Int = 0,
    val stage: Int = 0,
    val due: Long = 0,
    val intervalDays: Int = 0,
    val lastPracticed: Long = 0,
    val recentIds: String = "",
)

@Serializable
data class ActivityDto(
    val bookId: String,
    val chapter: Int,
    val kind: String,
    val best: Int = 0,
    val count: Int = 0,
    val updatedAt: Long = 0,
)

@Serializable
data class ScenarioDto(
    val scenarioId: String,
    val step: String,
    val best: Int = 0,
    val count: Int = 0,
    val updatedAt: Long = 0,
)

@Serializable
data class InboxDto(
    val kind: String,
    val ref: String = "",
    val ru: String,
    val createdAt: Long = 0,
    val status: String = InboxItem.PENDING,
    val doneAt: Long = 0,
)

@Serializable
data class CheckDto(
    val key: String,
    val sentRu: String = "",
    val status: String = WordCheck.PENDING,
    val verdict: String = "",
    val oldRu: String = "",
    val newRu: String = "",
    val note: String = "",
    val error: String = "",
    val requestedAt: Long = 0,
    val doneAt: Long = 0,
)

const val MAX_STAGE = 6
const val KNOWN_STAGE = 3
const val KNOWN_INTERVAL_DAYS = 7

fun today(): String = dayOf(System.currentTimeMillis())

/**
 * A topic's progress after a practice session ([UserData.recordGrammarSession]); the web version repeats it in
 * web/src/lib/grammar.ts (`sessionResult`), so change both together.
 */
fun grammarSessionResult(
    prev: GrammarProgress?,
    topicId: String,
    level: String,
    correct: Int,
    total: Int,
    shownIds: List<String>,
    at: Long,
): GrammarProgress {
    val cur = prev ?: GrammarProgress(topicId, level)
    val pct = if (total == 0) 0 else correct * 100 / total
    val stage = when {
        pct >= 80 -> cur.stage + 1
        pct < 60 -> cur.stage - 1
        else -> cur.stage
    }.coerceIn(0, MAX_STAGE)
    val interval = when {
        pct < 60 -> 0
        pct < 80 -> maxOf(1, cur.intervalDays)
        cur.intervalDays == 0 -> 1
        else -> minOf(120, cur.intervalDays * 2 + 1)
    }
    val recent = (shownIds + cur.recentIds.split(',').filter { it.isNotBlank() }).distinct().take(60)
    return cur.copy(
        level = level,
        sessions = cur.sessions + 1,
        attempts = cur.attempts + total,
        correct = cur.correct + correct,
        lastPct = pct,
        bestPct = maxOf(cur.bestPct, pct),
        stage = stage,
        intervalDays = interval,
        due = at + interval * 24L * 60 * 60 * 1000,
        lastPracticed = at,
        recentIds = recent.joinToString(","),
    )
}

/** The local day of a moment, "yyyy-MM-dd" (the key of [DailyStats]). */
fun dayOf(at: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(at))

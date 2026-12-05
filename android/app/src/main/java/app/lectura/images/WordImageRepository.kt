package app.lectura.images

import android.util.Log
import app.lectura.data.WordImage
import app.lectura.data.WordImageDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.text.Normalizer
import java.util.Locale

sealed interface WordImageState {
    data object Loading : WordImageState
    data class Ready(
        val file: File,
        val author: String?,
        val pageUrl: String?,
        val source: String = ImageHit.PIXABAY,
    ) : WordImageState
    data object NotFound : WordImageState

    /** Пользователь выбрал «Убрать картинку» — ничего не показываем и не ищем. */
    data object Hidden : WordImageState
    data class Error(val message: String) : WordImageState
}

/**
 * Картинки к словам карточек: Room → локальный файл; если нет — пиктограмма ARASAAC, затем фото Pixabay
 * (по требованию), скачивание, запись в Room. Повторно в сеть не ходим: найденная картинка дальше
 * показывается офлайн.
 */
class WordImageRepository(
    private val dao: WordImageDao,
    private val api: PixabayApi,
    private val arasaac: ArasaacApi,
    private val downloader: ImageDownloader,
    private val now: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val inFlight = HashMap<String, Deferred<WordImageState>>()
    private val changes = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /**
     * Картинка слова; после «Другая картинка» / «Убрать картинку» выдаёт новое состояние.
     * Never throws: the card collects it in composition, where an exception closes the app (the 0.16.3 crash).
     */
    fun image(word: String, translation: String? = null): Flow<WordImageState> = flow {
        val key = normalize(word)
        if (key.isEmpty()) {
            emit(WordImageState.NotFound)
            return@flow
        }
        val cached = cached(dao.get(key))
        if (cached != null) {
            emit(cached)
        } else {
            emit(WordImageState.Loading)
            emit(resolve(word, translation))
        }
        changes.filter { it == key }.collect { emit(cached(dao.get(key)) ?: WordImageState.NotFound) }
    }.catch { e ->
        if (e is CancellationException) throw e
        warn("image flow for '$word'", e)
        emit(WordImageState.Error(FAILED))
    }

    /** Найти и скачать (или вернуть уже скачанное). Параллельные вызовы для одного слова ждут один результат. */
    suspend fun resolve(word: String, translation: String? = null, force: Boolean = false): WordImageState {
        val key = normalize(word)
        if (key.isEmpty()) return WordImageState.NotFound
        val job = mutex.withLock {
            inFlight[key]?.takeIf { it.isActive } ?: scope.async { load(key, translation, force) }.also { inFlight[key] = it }
        }
        return try {
            job.await()
        } finally {
            mutex.withLock { if (inFlight[key] === job && job.isCompleted) inFlight.remove(key) }
        }
    }

    /** Фоновая предзагрузка (например, следующих 5 карточек). Ошибки не важны — попробуем при показе. */
    fun prefetch(words: List<Pair<String, String?>>) {
        if (words.isEmpty()) return
        scope.launch { for ((w, tr) in words) runCatching { resolve(w, tr) } }
    }

    /**
     * «Другая картинка»: следующий кандидат. Когда пиктограммы кончились — фото Pixabay; когда просмотрено
     * всё (или кандидатам больше 24 ч) — новый поиск с начала.
     */
    suspend fun next(word: String, translation: String? = null): WordImageState {
        val key = normalize(word)
        val state = try {
            val rec = dao.get(key)
            val fresh = rec?.let(::freshCandidates)
            var hits = fresh ?: search(key, translation)
            var fetchedAt = if (fresh != null) rec.candidatesFetchedAt ?: now() else now()
            var start = if (fresh != null) rec.candidateIndex + 1 else hits.indexOfFirst { !it.isShown(rec) }
            if (start !in hits.indices && api.hasKey && hits.none { it.source == ImageHit.PIXABAY }) {
                val from = hits.size
                hits = hits + pixabay(key, translation)
                fetchedAt = now()
                start = (from until hits.size).firstOrNull { !hits[it].isShown(rec) } ?: -1
            }
            if (start !in hits.indices && fresh != null) {
                hits = search(key, translation)
                fetchedAt = now()
                start = hits.indexOfFirst { !it.isShown(rec) }
            }
            if (start !in hits.indices) cached(rec) ?: WordImageState.NotFound else store(key, hits, start, fetchedAt, rec)
        } catch (e: PixabayKeyException) {
            WordImageState.Error(e.message ?: PixabayApi.NO_KEY)
        } catch (e: IOException) {
            WordImageState.Error(OFFLINE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            warn("next image for '$key'", e)
            WordImageState.Error(FAILED)
        }
        changes.tryEmit(key)
        return state
    }

    /**
     * Один раз после перехода на ARASAAC: сбросить автоматически выбранные фото и «не найдено», чтобы при
     * следующем показе слово искалось заново, сначала среди пиктограмм. Выбор через «Другая картинка»
     * (candidateIndex > 0) и «Убрать картинку» не трогаем.
     */
    suspend fun retryWithPictograms() {
        for (rec in dao.autoPicked()) {
            if (ImageHit.sourceOf(rec.pageUrl) != ImageHit.PIXABAY) continue
            rec.localPath?.let { File(it).delete() }
            dao.delete(rec.word)
            changes.tryEmit(rec.word)
        }
        dao.deleteNotFound()
    }

    /**
     * The card's translation changed («Проверить перевод», docs/review.md): an automatically picked picture may show
     * the old meaning (banco «скамейка» → «банк»: ARASAAC's homonyms are ordered by the translation), so it is searched
     * again with the new one. A picture chosen with «Другая картинка» and «Убрать картинку» stay; a word whose picture
     * was never looked up needs nothing — its first show uses the new translation. Never throws.
     */
    suspend fun retranslate(word: String, translation: String) {
        val key = normalize(word)
        if (key.isEmpty()) return
        try {
            val rec = dao.get(key) ?: return
            val auto = rec.status == WordImage.NOT_FOUND || (rec.status == WordImage.FOUND && rec.candidateIndex == 0)
            if (!auto) return
            rec.localPath?.let { File(it).delete() }
            dao.delete(key)
            resolve(word, translation)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            warn("retranslate '$key'", e)
        }
        changes.tryEmit(key)
    }

    /** «Убрать картинку»: файл удаляется, слово больше не ищем. */
    suspend fun disable(word: String) {
        val key = normalize(word)
        try {
            val rec = dao.get(key)
            rec?.localPath?.let { File(it).delete() }
            dao.upsert(
                (rec ?: WordImage(word = key, status = WordImage.DISABLED, updatedAt = now()))
                    .copy(status = WordImage.DISABLED, localPath = null, updatedAt = now()),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            warn("disable '$key'", e)
        }
        changes.tryEmit(key)
    }

    /** Состояние без сети: готовый файл, «убрано» или недавнее «не найдено»; null — нужно искать. */
    private fun cached(rec: WordImage?): WordImageState? {
        rec ?: return null
        return when (rec.status) {
            WordImage.DISABLED -> WordImageState.Hidden
            WordImage.FOUND, WordImage.MANUAL ->
                rec.localPath?.let(::File)?.takeIf { it.isFile }
                    ?.let { WordImageState.Ready(it, rec.author, rec.pageUrl, ImageHit.sourceOf(rec.pageUrl)) }
            WordImage.NOT_FOUND -> if (now() - rec.updatedAt < NOT_FOUND_RETRY_MS) WordImageState.NotFound else null
            else -> null
        }
    }

    /**
     * The repository boundary: a picture problem of any kind ends here as [WordImageState.Error] (at worst no
     * picture), never as an exception — it would reach the card's composition and close the app.
     */
    private suspend fun load(key: String, translation: String?, force: Boolean): WordImageState =
        try {
            loadOrThrow(key, translation, force)
        } catch (e: PixabayKeyException) {
            WordImageState.Error(e.message ?: PixabayApi.NO_KEY)
        } catch (e: IOException) {
            runCatching { Log.w(TAG, "image for '$key': ${e.message}") }
            WordImageState.Error(OFFLINE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            warn("image for '$key'", e)
            WordImageState.Error(FAILED)
        }

    private suspend fun loadOrThrow(key: String, translation: String?, force: Boolean): WordImageState {
        val rec = dao.get(key)
        if (!force) cached(rec)?.let { return it }
        if (rec?.status == WordImage.DISABLED) return WordImageState.Hidden
        return run {
            // Запись есть, а файл пропал: берём того же кандидата, если ссылки ещё живы, иначе ищем заново.
            val fresh = rec?.takeIf { it.status == WordImage.FOUND }?.let(::freshCandidates)
            if (fresh != null && rec.candidateIndex in fresh.indices) {
                return store(key, fresh, rec.candidateIndex, rec.candidatesFetchedAt ?: now(), rec)
            }
            val hits = search(key, translation)
            if (hits.isEmpty()) {
                dao.upsert(WordImage(word = key, status = WordImage.NOT_FOUND, updatedAt = now()))
                WordImageState.NotFound
            } else {
                store(key, hits, 0, now(), rec)
            }
        }
    }

    /**
     * Пиктограмма ARASAAC (по смыслу, с учётом перевода) → фото Pixabay. ARASAAC недоступен — сразу Pixabay;
     * без ключа Pixabay и без пиктограммы — [PixabayKeyException].
     */
    private suspend fun search(key: String, translation: String?): List<ImageHit> {
        val pictograms = try {
            arasaac.find(key, translation)
        } catch (e: IOException) {
            if (!api.hasKey) throw e
            runCatching { Log.w(TAG, "ARASAAC for '$key': ${e.message}") }
            emptyList()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Anything unexpected from ARASAAC is «ARASAAC unreachable», not the end of the search.
            warn("ARASAAC for '$key'", e)
            if (!api.hasKey) throw IOException("ARASAAC: ${e.message}", e)
            emptyList()
        }
        return pictograms.ifEmpty { pixabay(key, translation) }
    }

    /** photo (es) → illustration (es) → перевод (ru). */
    private suspend fun pixabay(key: String, translation: String?): List<ImageHit> {
        if (!api.hasKey) throw PixabayKeyException(PixabayApi.NO_KEY)
        api.search(key, "es", "photo").hits.takeIf { it.isNotEmpty() }?.let { return it }
        api.search(key, "es", "illustration").hits.takeIf { it.isNotEmpty() }?.let { return it }
        val tr = translation?.let(::cleanTranslation).orEmpty()
        if (tr.isNotEmpty()) api.search(tr, "ru", "photo").hits.takeIf { it.isNotEmpty() }?.let { return it }
        return emptyList()
    }

    /** Скачать кандидата [index] (если ссылка умерла — следующего) и записать в Room; старый файл удаляется. */
    private suspend fun store(
        key: String,
        hits: List<ImageHit>,
        index: Int,
        fetchedAt: Long,
        old: WordImage?,
    ): WordImageState {
        var last: IOException? = null
        for (i in index until minOf(hits.size, index + 3)) {
            val hit = hits[i]
            val file = try {
                val name = if (hit.source == ImageHit.ARASAAC) "${slug(key)}-a${hit.id}.png" else "${slug(key)}-${hit.id}.jpg"
                downloader.save(hit.webformatURL, name)
            } catch (e: IOException) {
                last = e
                continue
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = IOException("картинка: ${e.message}", e)
                continue
            }
            old?.localPath?.takeIf { it != file.path }?.let { File(it).delete() }
            dao.upsert(
                WordImage(
                    word = key, status = WordImage.FOUND, localPath = file.path, pixabayId = hit.id,
                    pageUrl = hit.pageURL, author = hit.user, candidatesJson = json.encodeToString(hits),
                    candidatesFetchedAt = fetchedAt, candidateIndex = i, updatedAt = now(),
                ),
            )
            return WordImageState.Ready(file, hit.user, hit.pageURL, hit.source)
        }
        throw last ?: IOException("нет картинок")
    }

    /** Этот кандидат сейчас на карточке (id ARASAAC и Pixabay могут совпасть — сверяем и ссылку). */
    private fun ImageHit.isShown(rec: WordImage?): Boolean =
        rec != null && id == rec.pixabayId && pageURL == rec.pageUrl

    private fun freshCandidates(rec: WordImage): List<ImageHit>? {
        val at = rec.candidatesFetchedAt ?: return null
        if (now() - at >= CANDIDATES_TTL_MS) return null
        return rec.candidatesJson?.let { runCatching { json.decodeFromString<List<ImageHit>>(it) }.getOrNull() }
    }

    companion object {
        private const val TAG = "WordImages"
        /** [WordImageState.Error] messages are technical; WordImageView shows them in the interface language. */
        const val OFFLINE = "offline"
        const val FAILED = "failed"

        /** Log.w with the stack trace; android.util.Log is absent in unit tests. */
        private fun warn(what: String, e: Throwable) {
            runCatching { Log.w(TAG, what, e) }
        }
        const val NOT_FOUND_RETRY_MS = 7L * 24 * 3600 * 1000
        const val CANDIDATES_TTL_MS = 24L * 3600 * 1000
        private val ES = Locale.forLanguageTag("es")
        private val ARTICLE = Regex("""^(el|la|los|las|un|una|unos|unas)\s+""")

        /** «  La Manzana » → «manzana». Диакритика остаётся: año ≠ ano. */
        fun normalize(word: String): String =
            word.trim().lowercase(ES)
                .trim { !it.isLetterOrDigit() }
                .replace(Regex("""\s+"""), " ")
                .replace(ARTICLE, "")

        /** «есть, кушать (разг.)» → «есть». */
        fun cleanTranslation(ru: String): String =
            ru.replace(Regex("""\(.*?\)"""), " ").split(',', ';', '/').first().trim()

        /** Имя файла: без диакритики и пробелов (само слово хранится в Room как есть). */
        fun slug(key: String): String =
            Normalizer.normalize(key, Normalizer.Form.NFD).replace(Regex("""\p{M}"""), "")
                .replace(Regex("""[^a-z0-9]+"""), "_").trim('_').ifEmpty { "w" }
    }
}

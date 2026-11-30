package app.lectura

import app.lectura.data.WordImage
import app.lectura.data.WordImageDao
import app.lectura.images.ArasaacApi
import app.lectura.images.ImageDownloader
import app.lectura.images.ImageHit
import app.lectura.images.PixabayApi
import app.lectura.images.PixabayKeyException
import app.lectura.images.RateLimiter
import app.lectura.images.WordImageRepository
import app.lectura.images.WordImageState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class WordNormalizeTest {
    @Test
    fun articlesCaseAndPunctuation() {
        assertEquals("manzana", WordImageRepository.normalize("  La Manzana "))
        assertEquals("perros", WordImageRepository.normalize("los perros"))
        assertEquals("casa", WordImageRepository.normalize("una casa"))
        assertEquals("hola", WordImageRepository.normalize("¡Hola!"))
        assertEquals("helado", WordImageRepository.normalize("helado")) // «el» только отдельным словом
        assertEquals("elefante", WordImageRepository.normalize("el elefante"))
    }

    @Test
    fun diacriticsAreKept() {
        assertEquals("año", WordImageRepository.normalize("Año"))
        assertEquals("ano", WordImageRepository.normalize("ano"))
        assertEquals("pingüino", WordImageRepository.normalize("el Pingüino"))
        assertEquals("ano", WordImageRepository.slug("año")) // имя файла — без диакритики, ключ в Room — с ней
    }

    @Test
    fun translationTakesFirstMeaning() {
        assertEquals("есть", WordImageRepository.cleanTranslation("есть, кушать (разг.)"))
        assertEquals("яблоко", WordImageRepository.cleanTranslation("яблоко"))
    }
}

class RateLimiterTest {
    @Test
    fun waitsWhenWindowIsFull() = runBlocking {
        var t = 0L
        val sleeps = mutableListOf<Long>()
        val limiter = RateLimiter(3, now = { t }, sleep = { sleeps += it; t += it })
        repeat(3) { limiter.acquire() }
        assertTrue(sleeps.isEmpty())
        limiter.acquire()
        assertEquals(1, sleeps.size)
        assertTrue(t >= 60_000)
    }
}

private fun json(totalHits: Int, vararg ids: Long) = MockResponse.Builder()
    .code(200)
    .addHeader("Content-Type", "application/json")
    .body(
        """{"total":$totalHits,"totalHits":$totalHits,"hits":[""" + ids.joinToString(",") {
            """{"id":$it,"webformatURL":"https://cdn.example/$it.jpg","pageURL":"https://pixabay.com/photos/$it/","user":"author$it","tags":"t"}"""
        } + "]}",
    )

class PixabayApiTest {
    private lateinit var server: MockWebServer
    private val sleeps = mutableListOf<Long>()

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After fun tearDown() = server.close()

    private fun api(key: String = "secret") = PixabayApi(
        OkHttpClient(), key, server.url("/api/"),
        limiter = RateLimiter(1000), sleep = { sleeps += it },
    )

    @Test
    fun successParsesHitsAndSendsParams() = runBlocking {
        server.enqueue(json(2, 1, 2).build())
        val r = api().search("manzana")
        assertEquals(2, r.totalHits)
        assertEquals(listOf(1L, 2L), r.hits.map { it.id })
        val url = server.takeRequest().url
        assertEquals("secret", url.queryParameter("key"))
        assertEquals("manzana", url.queryParameter("q"))
        assertEquals("es", url.queryParameter("lang"))
        assertEquals("photo", url.queryParameter("image_type"))
        assertEquals("true", url.queryParameter("safesearch"))
        assertEquals("10", url.queryParameter("per_page"))
    }

    @Test
    fun emptyResult() = runBlocking {
        server.enqueue(json(0).build())
        assertTrue(api().search("xyzzy").hits.isEmpty())
    }

    @Test
    fun badKeyIsNotRetried() = runBlocking {
        server.enqueue(MockResponse.Builder().code(400).body("[ERROR 400] Invalid or missing API key").build())
        try {
            api().search("manzana")
            fail("ждали PixabayKeyException")
        } catch (_: PixabayKeyException) {
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun blankKeyMakesNoRequest() = runBlocking {
        try {
            api(key = "").search("manzana")
            fail("ждали PixabayKeyException")
        } catch (e: PixabayKeyException) {
            assertEquals(PixabayApi.NO_KEY, e.message)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun rateLimitIsRetriedAfterReset() = runBlocking {
        server.enqueue(MockResponse.Builder().code(429).addHeader("X-RateLimit-Reset", "2").build())
        server.enqueue(json(1, 7).build())
        assertEquals(7L, api().search("manzana").hits.single().id)
        assertEquals(2, server.requestCount)
        assertEquals(listOf(2000L), sleeps)
    }

    @Test
    fun serverErrorsGiveUpAfterThreeRetries() = runBlocking {
        repeat(4) { server.enqueue(MockResponse.Builder().code(503).build()) }
        try {
            api().search("manzana")
            fail("ждали IOException")
        } catch (_: IOException) {
        }
        assertEquals(4, server.requestCount)
    }

    @Test
    fun keyIsRedactedInLogs() {
        val url = server.url("/api/").newBuilder().addQueryParameter("key", "secret").addQueryParameter("q", "x").build()
        val s = PixabayApi.redact(url)
        assertFalse(s.contains("secret"))
        assertTrue(s.contains("key=***"))
    }
}

/** DAO в памяти — проверяем логику репозитория без Room. */
private class FakeDao : WordImageDao {
    val rows = HashMap<String, WordImage>()
    override suspend fun get(word: String) = rows[word]
    override suspend fun upsert(image: WordImage) {
        rows[image.word] = image
    }
    override suspend fun autoPicked() = rows.values.filter { it.status == WordImage.FOUND && it.candidateIndex == 0 }
    override suspend fun delete(word: String) {
        rows.remove(word)
    }
    override suspend fun deleteNotFound() {
        rows.values.removeAll { it.status == WordImage.NOT_FOUND }
    }
}

class WordImageRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var dir: File
    private val dao = FakeDao()
    private var now = 1_000_000L

    /** Ответы Pixabay по (q, image_type); картинки — /img/<id>.jpg. */
    private val search = HashMap<Pair<String, String>, IntArray>()

    /** Ответы ARASAAC по (lang, q): id → ключевое слово; пиктограммы — /static/<id>/<id>_500.png. */
    private val pictograms = HashMap<Pair<String, String>, List<Pair<Int, String>>>()
    private var arasaacDown = false

    /** Raw ARASAAC bodies by (lang, q), taking precedence over [pictograms]: real-world odd shapes. */
    private val arasaacRaw = HashMap<Pair<String, String>, String>()

    /** Raw Pixabay body for any search, taking precedence over [search]. */
    private var pixabayRaw: String? = null

    /** Image responses: Content-Type and body (default: a tiny "jpeg"). */
    private var imageType = "image/jpeg"

    /** Запросы к поиску Pixabay. */
    @Volatile private var apiCalls = 0
    @Volatile private var arasaacCalls = 0

    @Before fun setUp() {
        dir = Files.createTempDirectory("img").toFile()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.url
                if (url.encodedPath.startsWith("/img/") || url.encodedPath.startsWith("/static/")) {
                    return MockResponse.Builder().code(200).addHeader("Content-Type", imageType)
                        .body(Buffer().write(ByteArray(100) { 1 })).build()
                }
                if (url.encodedPath.startsWith("/arasaac/")) {
                    arasaacCalls++
                    if (arasaacDown) return MockResponse.Builder().code(503).build()
                    val seg = url.pathSegments // arasaac, pictograms, <lang>, search, <q>
                    arasaacRaw[seg[2] to seg[4]]?.let { return MockResponse.Builder().code(200).body(it).build() }
                    val found = pictograms[seg[2] to seg[4]].orEmpty()
                    val body = "[" + found.joinToString(",") { (id, kw) ->
                        """{"_id":$id,"keywords":[{"keyword":"$kw","type":2}],"sex":false}"""
                    } + "]"
                    return MockResponse.Builder().code(if (found.isEmpty()) 404 else 200).body(body).build()
                }
                apiCalls++
                pixabayRaw?.let { return MockResponse.Builder().code(200).body(it).build() }
                val ids =search[url.queryParameter("q")!! to url.queryParameter("image_type")!!] ?: IntArray(0)
                val base = server.url("/").toString()
                val body = """{"totalHits":${ids.size},"hits":[""" + ids.joinToString(",") {
                    """{"id":$it,"webformatURL":"${base}img/$it.jpg","pageURL":"https://pixabay.com/p/$it/","user":"u$it"}"""
                } + "]}"
                return MockResponse.Builder().code(200).body(body).build()
            }
        }
        server.start()
    }

    @After fun tearDown() {
        server.close()
        dir.deleteRecursively()
    }

    private fun repo(key: String = "k") = WordImageRepository(
        dao,
        PixabayApi(OkHttpClient(), key, server.url("/api/"), limiter = RateLimiter(1000), sleep = {}),
        ArasaacApi(OkHttpClient(), server.url("/arasaac/"), server.url("/static/")),
        ImageDownloader(OkHttpClient(), dir),
        now = { now },
    )

    @Test
    fun manzanaGetsFirstPhotoAndIsStored() = runBlocking {
        search["manzana" to "photo"] = intArrayOf(11, 12, 13)
        val s = repo().resolve("la manzana", "яблоко") as WordImageState.Ready
        assertTrue(s.file.isFile)
        assertEquals("u11", s.author)
        assertEquals(dir, s.file.parentFile)
        val row = dao.rows["manzana"]!!
        assertEquals(WordImage.FOUND, row.status)
        assertEquals(11L, row.pixabayId)
    }

    @Test
    fun secondRequestDoesNotUseNetwork() = runBlocking {
        search["manzana" to "photo"] = intArrayOf(11)
        val r = repo()
        r.resolve("manzana")
        assertEquals(1, arasaacCalls) // пиктограммы нет — дальше Pixabay
        val calls = server.requestCount
        assertTrue(r.resolve("manzana") is WordImageState.Ready)
        assertEquals(calls, server.requestCount)
    }

    @Test
    fun fallbackChainPhotoIllustrationTranslationNotFound() = runBlocking {
        assertEquals(WordImageState.NotFound, repo().resolve("xyzzy", "ничто"))
        assertEquals(3, apiCalls) // photo → illustration → перевод
        assertEquals(WordImage.NOT_FOUND, dao.rows["xyzzy"]!!.status)
        // «не найдено» не ищем повторно 7 дней
        assertEquals(WordImageState.NotFound, repo().resolve("xyzzy", "ничто"))
        assertEquals(3, apiCalls)
    }

    @Test
    fun illustrationAndTranslationFallbacks() = runBlocking {
        search["dragón" to "illustration"] = intArrayOf(21)
        assertTrue(repo().resolve("dragón") is WordImageState.Ready)
        assertEquals(21L, dao.rows["dragón"]!!.pixabayId)
        search["кот" to "photo"] = intArrayOf(31)
        assertTrue(repo().resolve("gatito", "кот") is WordImageState.Ready)
        assertEquals(31L, dao.rows["gatito"]!!.pixabayId)
    }

    @Test
    fun missingFileIsDownloadedAgain() = runBlocking {
        search["manzana" to "photo"] = intArrayOf(11)
        val r = repo()
        val first = r.resolve("manzana") as WordImageState.Ready
        first.file.delete()
        val api = apiCalls
        val again = r.resolve("manzana") as WordImageState.Ready
        assertTrue(again.file.isFile)
        assertEquals(api, apiCalls) // кандидаты свежие — только скачивание, без поиска
    }

    @Test
    fun otherPictureSwitchesCandidateAndDeletesOldFile() = runBlocking {
        search["manzana" to "photo"] = intArrayOf(11, 12)
        val r = repo()
        val first = r.resolve("manzana") as WordImageState.Ready
        val second = r.next("manzana") as WordImageState.Ready
        assertFalse(first.file.exists())
        assertTrue(second.file.isFile)
        assertEquals(12L, dao.rows["manzana"]!!.pixabayId)
        assertEquals(1, dao.rows["manzana"]!!.candidateIndex)
    }

    @Test
    fun disableHidesAndRemovesFile() = runBlocking {
        search["manzana" to "photo"] = intArrayOf(11)
        val r = repo()
        val first = r.resolve("manzana") as WordImageState.Ready
        r.disable("manzana")
        assertFalse(first.file.exists())
        val calls = server.requestCount
        assertEquals(WordImageState.Hidden, r.resolve("manzana"))
        assertEquals(calls, server.requestCount)
    }

    @Test
    fun noKeyAndNoPictogramGivesMessage() = runBlocking {
        val s = repo(key = "").resolve("manzana")
        assertEquals(WordImageState.Error(PixabayApi.NO_KEY), s)
        assertEquals(0, apiCalls)
        assertEquals(null, dao.rows["manzana"]) // не «не найдено»: появится ключ — найдём
    }

    @Test
    fun pictogramComesFirstAndWorksWithoutKey() = runBlocking {
        pictograms["es" to "garganta"] = listOf(3332 to "garganta")
        search["garganta" to "photo"] = intArrayOf(11)
        val s = repo(key = "").resolve("la garganta", "горло") as WordImageState.Ready
        assertEquals(ImageHit.ARASAAC, s.source)
        assertEquals(ArasaacApi.AUTHOR, s.author)
        assertTrue(s.file.name.endsWith("-a3332.png"))
        assertEquals(0, apiCalls)
        assertEquals(3332L, dao.rows["garganta"]!!.pixabayId)
        // из Room источник восстанавливается по ссылке
        assertEquals(ImageHit.ARASAAC, (repo().resolve("garganta") as WordImageState.Ready).source)
    }

    @Test
    fun homonymFollowsTranslation() = runBlocking {
        pictograms["es" to "banco"] = listOf(3062 to "banco", 3255 to "banco")
        pictograms["ru" to "скамейка"] = listOf(3255 to "скамейка", 4919 to "скамья")
        repo().resolve("banco", "скамейка (в парке)")
        assertEquals(3255L, dao.rows["banco"]!!.pixabayId)
        dao.rows.clear()
        repo().resolve("banco", "банк")
        assertEquals(3062L, dao.rows["banco"]!!.pixabayId) // перевод не совпал — порядок ARASAAC
    }

    @Test
    fun onlyExactKeywordCounts() = runBlocking {
        pictograms["es" to "cola"] = listOf(38324 to "pez gato de cola roja")
        search["cola" to "photo"] = intArrayOf(11)
        val s = repo().resolve("cola", "хвост") as WordImageState.Ready
        assertEquals(ImageHit.PIXABAY, s.source)
        assertEquals(11L, dao.rows["cola"]!!.pixabayId)
    }

    @Test
    fun reflexiveVerbFallsBackToBaseVerb() = runBlocking {
        pictograms["es" to "acercar"] = listOf(5000 to "acercar")
        val s = repo().resolve("acercarse", "приближаться") as WordImageState.Ready
        assertEquals(ImageHit.ARASAAC, s.source)
        assertTrue(s.pageUrl!!.endsWith("/5000/acercar"))
    }

    @Test
    fun arasaacDownFallsBackToPixabay() = runBlocking {
        arasaacDown = true
        search["manzana" to "photo"] = intArrayOf(11)
        val s = repo().resolve("manzana") as WordImageState.Ready
        assertEquals(ImageHit.PIXABAY, s.source)
    }

    @Test
    fun otherPictureGoesFromPictogramsToPhotos() = runBlocking {
        pictograms["es" to "garganta"] = listOf(3332 to "garganta", 28761 to "garganta")
        search["garganta" to "photo"] = intArrayOf(11)
        val r = repo()
        r.resolve("garganta")
        assertEquals(0, apiCalls)
        assertEquals(28761L, (r.next("garganta") as WordImageState.Ready).let { dao.rows["garganta"]!!.pixabayId })
        assertEquals(0, apiCalls) // вторая пиктограмма — из кандидатов
        val photo = r.next("garganta") as WordImageState.Ready
        assertEquals(ImageHit.PIXABAY, photo.source)
        assertEquals(2, dao.rows["garganta"]!!.candidateIndex)
        // всё просмотрено — по кругу, снова пиктограммы
        assertEquals(ImageHit.ARASAAC, (r.next("garganta") as WordImageState.Ready).source)
    }

    @Test
    fun retryWithPictogramsResetsOnlyAutoPickedPhotos() = runBlocking {
        search["garganta" to "photo"] = intArrayOf(11, 12)
        search["mesa" to "photo"] = intArrayOf(21, 22)
        val r = repo()
        val auto = r.resolve("garganta") as WordImageState.Ready
        r.resolve("mesa")
        val chosen = r.next("mesa") as WordImageState.Ready // выбрана вручную
        r.resolve("xyzzy")
        r.disable("perro")
        pictograms["es" to "garganta"] = listOf(3332 to "garganta")

        r.retryWithPictograms()
        assertFalse(auto.file.exists())
        assertEquals(null, dao.rows["garganta"])
        assertEquals(null, dao.rows["xyzzy"])
        assertTrue(chosen.file.isFile)
        assertEquals(WordImage.DISABLED, dao.rows["perro"]!!.status)
        assertEquals(ImageHit.ARASAAC, (r.resolve("garganta") as WordImageState.Ready).source)
    }

    @Test
    fun retranslateSearchesAutoPickedPictureAgain() = runBlocking {
        pictograms["es" to "banco"] = listOf(3062 to "banco", 3255 to "banco")
        pictograms["ru" to "скамейка"] = listOf(3255 to "скамейка")
        pictograms["ru" to "банк"] = listOf(3062 to "банк")
        val r = repo()
        r.resolve("banco", "скамейка")
        assertEquals(3255L, dao.rows["banco"]!!.pixabayId)
        r.retranslate("banco", "банк; скамейка")
        assertEquals(3062L, dao.rows["banco"]!!.pixabayId) // the picture follows the fixed meaning
        assertTrue(File(dao.rows["banco"]!!.localPath!!).isFile)
    }

    @Test
    fun retranslateKeepsChosenAndHiddenPictures() = runBlocking {
        pictograms["es" to "banco"] = listOf(3062 to "banco", 3255 to "banco")
        val r = repo()
        r.resolve("banco", "банк")
        val chosen = r.next("banco") as WordImageState.Ready // «Другая картинка»
        r.disable("perro")
        val calls = arasaacCalls
        r.retranslate("banco", "скамейка")
        r.retranslate("perro", "собака")
        r.retranslate("mesa", "стол") // never shown — nothing to do, no network
        assertEquals(calls, arasaacCalls)
        assertTrue(chosen.file.isFile)
        assertEquals(1, dao.rows["banco"]!!.candidateIndex)
        assertEquals(WordImage.DISABLED, dao.rows["perro"]!!.status)
        assertEquals(null, dao.rows["mesa"])
    }

    @Test
    fun oldCandidatesWithoutSourceReadAsPixabay() {
        val hit = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString<List<ImageHit>>("""[{"id":1,"webformatURL":"u","pageURL":"https://pixabay.com/p/1/"}]""")
        assertEquals(ImageHit.PIXABAY, hit.single().source)
        assertEquals(ImageHit.ARASAAC, ImageHit.sourceOf("https://arasaac.org/pictograms/es/1/x"))
    }

    /**
     * The 0.16.3 crash: the Russian search for a homonym returned a pictogram with `"keyword": null` (real ARASAAC data,
     * e.g. 6481 «он, ему, ей, Вам, его…», 7194 «для», 7212 «через, на»). That threw a SerializationException, which is
     * not an IOException, so it escaped the repository and crashed the card's composition.
     */
    @Test
    fun nullKeywordInRussianSearchDoesNotCrash() = runBlocking {
        pictograms["es" to "banco"] = listOf(3062 to "banco", 3255 to "banco")
        arasaacRaw["ru" to "для"] = """[{"_id":7194,"keywords":[{"keyword":"для","type":6},{"type":6,"keyword":null,"hasLocution":false}]},
            {"_id":3255,"keywords":[{"keyword":null}]}]"""
        val s = repo().resolve("banco", "для") as WordImageState.Ready
        assertEquals(ImageHit.ARASAAC, s.source)
        assertEquals(3255L, dao.rows["banco"]!!.pixabayId) // the odd entry still counts
    }

    @Test
    fun oddArasaacEntriesAreSkipped() = runBlocking {
        arasaacRaw["es" to "mesa"] = """[{"keywords":[{"keyword":"mesa"}]},{"_id":null},"x",
            {"_id":2,"keywords":null},{"_id":3,"keywords":[null,{"keyword":"mesa","plural":null}],"sex":null}]"""
        val s = repo().resolve("mesa", "стол") as WordImageState.Ready
        assertEquals(3L, dao.rows["mesa"]!!.pixabayId)
        assertEquals(ImageHit.ARASAAC, s.source)
    }

    @Test
    fun arasaacGarbageFallsBackToPixabay() = runBlocking {
        arasaacRaw["es" to "manzana"] = "<html>captive portal</html>"
        search["manzana" to "photo"] = intArrayOf(11)
        assertEquals(ImageHit.PIXABAY, (repo().resolve("manzana") as WordImageState.Ready).source)
        arasaacRaw["es" to "pera"] = """{"error":"not an array"}"""
        search["pera" to "photo"] = intArrayOf(12)
        assertEquals(ImageHit.PIXABAY, (repo().resolve("pera") as WordImageState.Ready).source)
    }

    @Test
    fun pixabayGarbageGivesErrorNotCrash() = runBlocking {
        pixabayRaw = "<html>oops</html>"
        assertTrue(repo().resolve("manzana") is WordImageState.Error)
        pixabayRaw = """{"totalHits":2,"hits":[{"id":1},{"webformatURL":"x"},null,{"id":5,"webformatURL":"not a url"}]}"""
        assertTrue(repo().resolve("pera") is WordImageState.Error) // the only usable hit has a broken link
        assertEquals(null, dao.rows["pera"]) // not «not found»: try again next time
    }

    @Test
    fun nonImageDownloadGivesErrorNotCrash() = runBlocking {
        pictograms["es" to "mesa"] = listOf(3 to "mesa")
        imageType = "text/html"
        assertTrue(repo().resolve("mesa") is WordImageState.Error)
    }

    @Test
    fun imageFlowNeverThrows() = runBlocking {
        val broken = object : WordImageDao by dao {
            override suspend fun get(word: String): WordImage? = throw IllegalStateException("db closed")
        }
        val r = WordImageRepository(
            broken,
            PixabayApi(OkHttpClient(), "k", server.url("/api/"), limiter = RateLimiter(1000), sleep = {}),
            ArasaacApi(OkHttpClient(), server.url("/arasaac/"), server.url("/static/")),
            ImageDownloader(OkHttpClient(), dir),
        )
        assertTrue(r.image("mesa").first() is WordImageState.Error)
        assertTrue(r.resolve("mesa") is WordImageState.Error)
        assertTrue(r.next("mesa") is WordImageState.Error)
        r.disable("mesa") // no throw
    }
}

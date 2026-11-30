package app.lectura.images

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder

/** Real data has `"keyword": null` (e.g. Russian 6481 «он, ему…», 7194 «для», 7212 «через, на»), so both are optional. */
@Serializable
data class ArasaacKeyword(val keyword: String? = null, val plural: String? = null)

@Serializable
data class ArasaacPictogram(
    @SerialName("_id") val id: Long,
    val keywords: List<ArasaacKeyword?> = emptyList(),
    val sex: Boolean = false,
    val violence: Boolean = false,
)

/**
 * ARASAAC pictograms (https://arasaac.org, Gobierno de Aragón, author Sergio Palao, CC BY-NC-SA).
 * No API key. Every pictogram is tied to one meaning of a word and has keywords in many languages,
 * so a homonym («banco» = bank / bench) is resolved by the card's Russian translation.
 */
class ArasaacApi(
    private val client: OkHttpClient,
    private val baseUrl: HttpUrl = "https://api.arasaac.org/v1/".toHttpUrl(),
    private val staticUrl: HttpUrl = "https://static.arasaac.org/pictograms/".toHttpUrl(),
) {
    /** GET /pictograms/{lang}/search/{query}. No results is HTTP 404 with `[]`. A reply that isn't a JSON list — IOException. */
    suspend fun search(lang: String, query: String): List<ArasaacPictogram> = withContext(Dispatchers.IO) {
        val url = baseUrl.newBuilder()
            .addPathSegment("pictograms").addPathSegment(lang).addPathSegment("search")
            .addPathSegment(query.take(100))
            .build()
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            when {
                r.code == 404 -> emptyList()
                r.isSuccessful -> parse(r.body.string())
                else -> throw IOException("ARASAAC: HTTP ${r.code}")
            }
        }
    }

    /**
     * Pictograms for a normalized Spanish word ([WordImageRepository.normalize]): only those whose keyword
     * is exactly the word (or its plural), the ones that match the Russian [translation] first.
     * A reflexive verb without its own pictogram falls back to the base verb (acercarse → acercar).
     */
    suspend fun find(word: String, translation: String?): List<ImageHit> {
        var query = word
        var found = exact(word, search("es", word))
        if (found.isEmpty() && REFLEXIVE.matches(word)) {
            query = word.dropLast(2)
            found = exact(query, search("es", query))
        }
        if (found.size > 1) {
            val ru = translation?.let(WordImageRepository::cleanTranslation).orEmpty()
            if (ru.isNotEmpty()) {
                // Only an ordering hint: whatever goes wrong here, ARASAAC's order stays.
                val ids = try {
                    search("ru", ru).mapTo(HashSet()) { it.id }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptySet()
                }
                found = found.sortedByDescending { it.id in ids } // stable: ARASAAC order within each group
            }
        }
        return found.take(MAX_HITS).map { p ->
            ImageHit(
                id = p.id,
                webformatURL = staticUrl.newBuilder().addPathSegment("${p.id}").addPathSegment("${p.id}_500.png")
                    .build().toString(),
                pageURL = "$PAGE_PREFIX${p.id}/" + URLEncoder.encode(query, "UTF-8").replace("+", "%20"),
                user = AUTHOR,
                source = ImageHit.ARASAAC,
            )
        }
    }

    private fun exact(word: String, hits: List<ArasaacPictogram>): List<ArasaacPictogram> =
        hits.filter { p ->
            !p.sex && !p.violence && p.keywords.any { k ->
                k?.keyword?.let(WordImageRepository::normalize) == word ||
                    k?.plural?.let(WordImageRepository::normalize) == word
            }
        }

    companion object {
        const val AUTHOR = "Sergio Palao"
        const val PAGE_PREFIX = "https://arasaac.org/pictograms/es/"
        private const val MAX_HITS = 10
        private val REFLEXIVE = Regex("""^\S+[aeií]rse$""")

        /** coerceInputValues: `null` where a field has a default (`"sex": null`, `"keywords": null`) → the default. */
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        /**
         * A search reply, tolerant to odd entries: an element that doesn't decode (no `_id`, not an object) is
         * skipped. Not JSON at all (a captive portal page) or not a list — IOException, i.e. «ARASAAC unreachable».
         */
        fun parse(body: String): List<ArasaacPictogram> {
            val root = try {
                json.parseToJsonElement(body)
            } catch (e: Exception) {
                throw IOException("ARASAAC: not JSON (${body.take(40)})", e)
            }
            if (root !is JsonArray) throw IOException("ARASAAC: not a list")
            return root.mapNotNull(::pictogram)
        }

        private fun pictogram(e: JsonElement): ArasaacPictogram? =
            try {
                json.decodeFromJsonElement(ArasaacPictogram.serializer(), e)
            } catch (_: Exception) {
                null
            }
    }
}

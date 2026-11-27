package eu.kanade.tachiyomi.extension.pt.blitztoons

import android.util.Base64
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.network.rateLimit
import keiyoushi.source.KeiSource
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonElement
import keiyoushi.utils.tryParse
import keiyoushi.utils.tryParseZonedDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.time.Instant

@Source
abstract class BlitzToons : KeiSource() {

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(3) { it.host == baseUrl.toHttpUrl().host }

    override suspend fun getPopularManga(page: Int): MangasPage = getSearchMangaList(page, "", FilterList(SortFilter("populares")))

    override suspend fun getLatestUpdates(page: Int): MangasPage = getSearchMangaList(page, "", FilterList(SortFilter("recentes")))

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val url = "$baseUrl/obras".toHttpUrl().newBuilder()
            .apply {
                if (query.isNotBlank()) {
                    addQueryParameter("q", query)
                }
                filters.filterIsInstance<UrlFilter>().forEach { it.addToUrl(this) }
            }
            .addQueryParameter("p", page.toString())
            .build()

        return client.get(url).asJsoup().toMangasPage()
    }

    private fun Document.toMangasPage(): MangasPage {
        val mangas = select("article.card")
            .filter { it.selectFirst(".card-type-novel") == null }
            .map { card ->
                val link = card.selectFirst("h3.card-title a")!!

                SManga.create().apply {
                    url = link.absUrl("href").toHttpUrl().pathSegments[1]
                    title = link.text()
                    thumbnail_url = card.selectFirst("img")?.absUrl("src")
                }
            }

        return MangasPage(mangas, selectFirst("nav.pager a:contains(Próxima)") != null)
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.pathSegments.firstOrNull() !in MANGA_PATH_SEGMENTS) return null
        val slug = url.pathSegments.getOrNull(1)?.takeIf(String::isNotEmpty) ?: return null
        val manga = SManga.create().apply { this.url = slug }

        return fetchMangaUpdate(manga, emptyList(), fetchDetails = true, fetchChapters = false)
            .manga
            .apply { initialized = true }
    }

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val document = client.get(getMangaUrl(manga)).asJsoup()

        return SMangaUpdate(
            manga = document.toSManga(manga.url),
            chapters = document.select("ul.chaplist li.chap:not(.chap-locked)").map(::toSChapter),
        )
    }

    private fun Document.toSManga(slug: String) = SManga.create().apply {
        url = slug
        title = selectFirst(".sbanner-txt h1")!!.text()
        thumbnail_url = selectFirst("img.sbanner-cover")?.absUrl("src")
        genre = select(".sbanner-txt .pill, .sgenres span").joinToString { it.text() }
        status = parseStatus(selectFirst("dl.smeta div:has(dt:contains(Status)) dd")?.text())
        description = buildString {
            selectFirst(".syn")?.text()?.let(::append)
            selectFirst("p.salt")?.text()?.takeIf(String::isNotEmpty)?.let {
                append("\n\nTítulos alternativos: ", it)
            }
        }.trim()
    }

    private fun parseStatus(status: String?): Int {
        val value = status?.lowercase() ?: return SManga.UNKNOWN

        return when {
            "lançamento" in value -> SManga.ONGOING
            "complet" in value -> SManga.COMPLETED
            "hiato" in value -> SManga.ON_HIATUS
            "cancel" in value -> SManga.CANCELLED
            else -> SManga.UNKNOWN
        }
    }

    private fun toSChapter(element: Element) = SChapter.create().apply {
        val segments = element.selectFirst("a.chap-alvo")!!.absUrl("href").toHttpUrl().pathSegments
        url = segments.drop(1).joinToString("/")
        name = element.selectFirst(".chap-nome")!!.text()
        chapter_number = segments.last().toFloatOrNull() ?: -1f
        date_upload = parseDate(element.selectFirst("time")?.attr("datetime"))
    }

    private fun parseDate(date: String?): Long = Instant.tryParse(date).takeIf { it != 0L }
        ?: JS_DATE_FORMAT.tryParseZonedDateTime(date?.substringBefore(" ("))

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val document = client.get(getChapterUrl(chapter)).asJsoup()
        val block = document.selectFirst("[data-block][data-pt]")
            ?: return document.select("div.pages img.page").mapIndexed { index, element -> Page(index, imageUrl = element.absUrl("src")) }
        val token = block.attr("data-pt")
        val slug = document.selectFirst("[data-reader]")?.attr("data-slug")?.takeIf(String::isNotEmpty)
            ?: chapter.url.substringBefore('/')
        val url = "$baseUrl/api/paginas".toHttpUrl().newBuilder()
            .addPathSegment(slug)
            .addPathSegment(block.attr("data-num"))
            .addQueryParameter("t", token)
            .build()
        val pageHeaders = headersBuilder()
            .set("Accept", "application/json")
            .set("X-BT-P", signPageToken(token, fetchPageKey(document)))
            .build()

        return client.get(url, pageHeaders).parseAs<PagesDto>().pages
            .mapIndexed { index, image -> Page(index, imageUrl = image) }
    }

    private suspend fun fetchPageKey(document: Document): String {
        val script = document.selectFirst("script[src*=/js/reader.js]")
            ?.absUrl("src")
            ?.takeIf(String::isNotEmpty)
            ?: return PAGE_KEY

        return client.get(script, ensureSuccess = false).use { PAGE_KEY_REGEX.find(it.body.string())?.groupValues?.get(2) } ?: PAGE_KEY
    }

    private fun signPageToken(token: String, key: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key.toByteArray(), "HmacSHA256")) }

        return Base64.encodeToString(mac.doFinal("p|$token".toByteArray()), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    override val supportsFilterFetching: Boolean get() = true

    override suspend fun fetchFilterData(): JsonElement = client.get("$baseUrl/obras")
        .asJsoup()
        .select("details.filter-gen a[href*=genero=]")
        .mapNotNull { element ->
            val slug = element.absUrl("href").toHttpUrl().queryParameter("genero") ?: return@mapNotNull null
            GenreDto(element.text(), slug)
        }
        .toJsonElement()

    override fun getFilterList(data: JsonElement?): FilterList {
        val genres = data?.parseAs<List<GenreDto>>()

        return FilterList(listOfNotNull(SortFilter(), TypeFilter(), StatusFilter(), genres?.let(::GenreFilter)))
    }

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/obra/${manga.url}"

    override fun getChapterUrl(chapter: SChapter): String = "$baseUrl/ler/${chapter.url}"

    companion object {
        private val MANGA_PATH_SEGMENTS = listOf("obra", "ler")
        private val JS_DATE_FORMAT = DateTimeFormatter.ofPattern("EEE MMM dd yyyy HH:mm:ss 'GMT'xx", Locale.ENGLISH)
        private const val PAGE_KEY = "WwjYZS9WcWwif89zgvfFdQlPfwS_vfOE"
        private val PAGE_KEY_REGEX = Regex("""\b(\w+)="([^"]{16,})"[\s\S]{0,3000}?importKey\("raw",\w+\.encode\(\1\)""")
    }
}

@Serializable
class PagesDto(
    @SerialName("paginas") val pages: List<String>,
)

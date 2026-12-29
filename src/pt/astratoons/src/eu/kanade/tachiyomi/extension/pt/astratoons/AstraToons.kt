package eu.kanade.tachiyomi.extension.pt.astratoons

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
import keiyoushi.utils.tryParseDate
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.format.DateTimeFormatter

@Source
abstract class AstraToons : KeiSource() {

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(3) {
        it.host == baseUrl.toHttpUrl().host && !it.encodedPath.startsWith("/manga/cdn/")
    }

    override suspend fun getPopularManga(page: Int): MangasPage = getSearchMangaList(page, "", FilterList(SortFilter("vistas")))

    override suspend fun getLatestUpdates(page: Int): MangasPage = getSearchMangaList(page, "", FilterList(SortFilter("atualizadas")))

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val url = "$baseUrl/manga/todos/".toHttpUrl().newBuilder()
            .addQueryParameter("page", page.toString())
            .apply {
                query.trim().takeIf(String::isNotEmpty)?.let { addQueryParameter("q", it) }
                filters.filterIsInstance<UrlFilter>().forEach { it.addToUrl(this) }
            }
            .build()
        val document = client.get(url).asJsoup()

        return MangasPage(document.select("article:has(> h2 a)").map(::toSManga), document.hasNextPage())
    }

    private fun toSManga(element: Element) = SManga.create().apply {
        val link = element.selectFirst("h2 a")!!
        url = "/comics/${link.absUrl("href").toHttpUrl().slug()}"
        title = link.text()
        thumbnail_url = element.selectFirst("img")?.absUrl("src")
    }

    private fun Document.hasNextPage() = selectFirst("nav[aria-label=Paginação] a[aria-label=Próxima]") != null

    private fun HttpUrl.slug(): String? {
        val segments = pathSegments.filter(String::isNotEmpty)

        return if (segments.firstOrNull() in SLUG_PREFIXES) segments.getOrNull(1) else segments.singleOrNull()
    }

    private val SManga.slug get() = url.substringAfterLast('/')

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.host.removePrefix("new.") != baseUrl.toHttpUrl().host) return null
        val slug = url.slug() ?: return null
        val document = client.get("$baseUrl/$slug/").asJsoup()
        if (document.selectFirst("#capitulos") == null) return null

        return document.toSManga("/comics/$slug").apply { initialized = true }
    }

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val document = client.get(getMangaUrl(manga)).asJsoup()

        return SMangaUpdate(
            manga = if (fetchDetails) document.toSManga(manga.url) else manga,
            chapters = if (fetchChapters) fetchChapters(manga, document) else chapters,
        )
    }

    private fun Document.toSManga(mangaUrl: String) = SManga.create().apply {
        url = mangaUrl
        title = selectFirst("h1")!!.text()
        thumbnail_url = selectFirst("img[alt$=Capa]")?.absUrl("src")
        description = select("[data-sinopse-texto] p").joinToString("\n\n", transform = Element::text)
        genre = select("h1 ~ div a[href*='genero=']").joinToString(transform = Element::text)
        val labels = select("div:has(+ h1) span.etiqueta").map { it.text().lowercase() }
        status = when {
            "em andamento" in labels || "em dia" in labels -> SManga.ONGOING
            "completo" in labels -> SManga.COMPLETED
            "hiato" in labels -> SManga.ON_HIATUS
            "cancelado" in labels -> SManga.CANCELLED
            else -> SManga.UNKNOWN
        }
    }

    private suspend fun fetchChapters(manga: SManga, firstPage: Document): List<SChapter> {
        val chapters = firstPage.toSChapters(manga.url).toMutableList()
        var document = firstPage
        var page = 1
        while (document.hasNextPage()) {
            page++
            document = client.get("${getMangaUrl(manga)}?page=$page").asJsoup()
            chapters += document.toSChapters(manga.url)
        }

        return chapters
    }

    private fun Document.toSChapters(mangaUrl: String): List<SChapter> = select("a[data-link-cap]").map { element ->
        SChapter.create().apply {
            val number = element.absUrl("href").toHttpUrl().pathSegments[3]
            url = "$mangaUrl/capitulo/$number"
            name = element.selectFirst("p.font-semibold span.truncate")!!.text()
            chapter_number = number.toFloatOrNull() ?: -1f
            date_upload = DATE_FORMAT.tryParseDate(element.selectFirst("span:has(i.fa-clock)")?.text())
        }
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> = client.get(getChapterUrl(chapter))
        .asJsoup()
        .select("#leitor [data-paginas] img")
        .mapIndexed { index, element -> Page(index, imageUrl = element.absUrl("src")) }

    override val supportsFilterFetching: Boolean get() = true

    override suspend fun fetchFilterData(): JsonElement = client.get("$baseUrl/manga/todos/")
        .asJsoup()
        .select("label:has(input[name=genero])")
        .map { GenreDto(it.text(), it.selectFirst("input")!!.attr("value")) }
        .toJsonElement()

    override fun getFilterList(data: JsonElement?): FilterList = FilterList(
        listOfNotNull(
            SortFilter(),
            TypeFilter(),
            StatusFilter(),
            data?.parseAs<List<GenreDto>>()?.let(::GenreFilter),
        ),
    )

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/${manga.slug}/"

    override fun getChapterUrl(chapter: SChapter): String = "$baseUrl/manga/${chapter.url.removePrefix("/comics/")}/"

    companion object {
        private val SLUG_PREFIXES = listOf("manga", "comics")
        private val DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    }
}

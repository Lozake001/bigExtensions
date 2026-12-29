package eu.kanade.tachiyomi.extension.pt.montetaiscanlator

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
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

@Source
abstract class MonteTaiScanlator : KeiSource() {

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(1, 1500.milliseconds) {
        it.host == baseUrl.toHttpUrl().host && !it.encodedPath.startsWith("/wp-content/")
    }

    override suspend fun getPopularManga(page: Int): MangasPage = getSearchMangaList(page, "", FilterList(SortFilter("views")))

    override suspend fun getLatestUpdates(page: Int): MangasPage = getSearchMangaList(page, "", FilterList(SortFilter("latest")))

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val url = "$baseUrl/obras/".toHttpUrl().newBuilder()
            .apply {
                query.trim().takeIf(String::isNotEmpty)?.let { addQueryParameter("s", it) }
                filters.filterIsInstance<SelectFilter>().forEach { it.addToUrl(this) }
                if (page > 1) addQueryParameter("mt_page", page.toString())
            }
            .build()
        val document = client.get(url).asJsoup()

        return MangasPage(document.select(".mtv-grid article.mtv-card").map(::toSManga), document.hasNextPage())
    }

    private fun toSManga(element: Element) = SManga.create().apply {
        url = element.selectFirst("a")!!.absUrl("href").toHttpUrl().pathSegments[1]
        title = element.selectFirst("h3")!!.text()
        thumbnail_url = element.selectFirst("img")?.absUrl("src")
    }

    private fun Document.hasNextPage() = selectFirst(".mtv-pagination a:contains(Próxima)") != null

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.pathSegments.firstOrNull() !in MANGA_PATHS) return null
        val slug = url.pathSegments.getOrNull(1)?.takeIf(String::isNotEmpty) ?: return null

        return client.get("$baseUrl/$MANGA_PATH/$slug/").asJsoup().toSManga(slug).apply { initialized = true }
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

    private fun Document.toSManga(slug: String) = SManga.create().apply {
        url = slug
        title = selectFirst("#mtv-work-title")!!.text()
        thumbnail_url = selectFirst("img.mtv-work-cover")?.absUrl("src")
        status = parseStatus(selectFirst(".mtv-work-copy .mtv-status")?.text())
        description = select(".mtv-work-synopsis-copy p").joinToString("\n\n", transform = Element::text)
    }

    private fun parseStatus(status: String?): Int {
        val value = status?.lowercase() ?: return SManga.UNKNOWN

        return when {
            "andamento" in value -> SManga.ONGOING
            "conclu" in value -> SManga.COMPLETED
            "pausa" in value || "hiato" in value -> SManga.ON_HIATUS
            "cancel" in value -> SManga.CANCELLED
            else -> SManga.UNKNOWN
        }
    }

    private suspend fun fetchChapters(manga: SManga, firstPage: Document): List<SChapter> {
        val chapters = firstPage.toSChapters().toMutableList()
        var document = firstPage
        var page = 1
        while (document.hasNextPage()) {
            page++
            document = client.get("${getMangaUrl(manga)}?mt_chapter_page=$page").asJsoup()
            chapters += document.toSChapters()
        }

        return chapters
    }

    private fun Document.toSChapters(): List<SChapter> = select(".mtv-chapter-list a.mtv-chapter").map { element ->
        SChapter.create().apply {
            url = element.absUrl("href").toHttpUrl().pathSegments.filter(String::isNotEmpty).drop(1).joinToString("/")
            name = element.selectFirst(".mtv-chapter-title")!!.ownText()
            chapter_number = CHAPTER_NUMBER.find(name)?.value?.replace(',', '.')?.toFloatOrNull() ?: -1f
            date_upload = Instant.tryParse(element.selectFirst("time")?.attr("datetime"))
        }
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> = client.get(getChapterUrl(chapter))
        .asJsoup()
        .select(".mtv-reader-pages img")
        .mapIndexed { index, element -> Page(index, imageUrl = element.absUrl("src")) }

    override val supportsFilterFetching: Boolean get() = true

    override suspend fun fetchFilterData(): JsonElement = client.get("$baseUrl/obras/")
        .asJsoup()
        .select("select[name=mt_genre] option")
        .filter { it.attr("value").isNotEmpty() }
        .map { GenreDto(it.text(), it.attr("value")) }
        .toJsonElement()

    override fun getFilterList(data: JsonElement?): FilterList = FilterList(
        listOfNotNull(
            SortFilter(),
            StatusFilter(),
            TypeFilter(),
            data?.parseAs<List<GenreDto>>()?.let(::GenreFilter),
        ),
    )

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/$MANGA_PATH/${manga.url}/"

    override fun getChapterUrl(chapter: SChapter): String = "$baseUrl/$MANGA_PATH/${chapter.url}/"

    companion object {
        private const val MANGA_PATH = "obra"
        private val MANGA_PATHS = listOf(MANGA_PATH, "manga")
        private val CHAPTER_NUMBER = Regex("""\d+(?:[.,]\d+)?""")
    }
}

package eu.kanade.tachiyomi.extension.pt.mangalivreto

import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.network.post
import keiyoushi.network.rateLimit
import keiyoushi.source.KeiSource
import keiyoushi.utils.firstInstanceOrNull
import keiyoushi.utils.tryParseDate
import kotlinx.serialization.json.JsonElement
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Source
abstract class MangaLivreTo : KeiSource() {

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(2) {
        it.host == baseUrl.toHttpUrl().host && !it.encodedPath.startsWith("/wp-content/")
    }

    override suspend fun getPopularManga(page: Int): MangasPage = getSearchMangaList(page, "", FilterList(SortFilter("views")))

    override suspend fun getLatestUpdates(page: Int): MangasPage = getSearchMangaList(page, "", FilterList(SortFilter("latest")))

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val search = query.trim()
        val order = filters.firstInstanceOrNull<SortFilter>()?.value.orEmpty()
        val body = FormBody.Builder()
            .add("action", "madara_load_more")
            .add("page", (page - 1).toString())
            .add("template", "madara-core/content/content-search")
            .add("vars[paged]", "1")
            .add("vars[template]", "search")
            .add("vars[post_type]", "wp-manga")
            .add("vars[post_status]", "publish")
            .add("vars[posts_per_page]", PAGE_SIZE.toString())
            .apply {
                if (search.isNotEmpty()) add("vars[s]", search)
                addOrder(order.ifEmpty { if (search.isEmpty()) "views" else "" })
                filters.firstInstanceOrNull<GenreFilter>()
                    ?.addTo(this, filters.firstInstanceOrNull<GenreModeFilter>()?.operator ?: "IN")
                filters.filterIsInstance<FormFilter>().forEach { it.addTo(this) }
            }
            .build()
        val mangas = client.post("$baseUrl/wp-admin/admin-ajax.php", body)
            .asJsoup()
            .select("div.c-tabs-item__content")
            .map(::toSManga)

        return MangasPage(mangas, mangas.size == PAGE_SIZE)
    }

    private fun toSManga(element: Element) = SManga.create().apply {
        val link = element.selectFirst("div.post-title a")!!

        url = link.absUrl("href").toHttpUrl().pathSegments[1]
        title = link.text()
        thumbnail_url = element.selectFirst("div.tab-thumb img")
            ?.absUrl("src")
            ?.takeIf(String::isNotEmpty)
            ?.replace(THUMBNAIL_SIZE, "$1")
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.pathSegments.firstOrNull() != MANGA_PATH) return null
        val slug = url.pathSegments.getOrNull(1)?.takeIf(String::isNotEmpty) ?: return null

        return client.get("$baseUrl/$MANGA_PATH/$slug/").asJsoup().toSManga(slug)
    }

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val document = client.get(getMangaUrl(manga)).asJsoup()

        return SMangaUpdate(manga = document.toSManga(manga.url), chapters = document.toSChapters())
    }

    private fun Document.toSManga(slug: String) = SManga.create().apply {
        url = slug
        title = selectFirst("div.post-title h1")!!.ownText()
        thumbnail_url = selectFirst("meta[property=og:image]")?.attr("content")?.takeIf(String::isNotBlank)
            ?: selectFirst("div.summary_image img")?.absUrl("src")?.replace(THUMBNAIL_SIZE, "$1")
        author = select("div.author-content a").joinToString(transform = Element::text).takeIf(String::isNotEmpty)
        artist = select("div.artist-content a").joinToString(transform = Element::text).takeIf(String::isNotEmpty)
        genre = select("div.genres-content a").joinToString(transform = Element::text)
        status = parseStatus(summaryItem("Status"))
        description = listOfNotNull(
            synopsis().takeIf(String::isNotEmpty),
            summaryItem("Alternativo")?.let { "Títulos alternativos: $it" },
        ).joinToString("\n\n")
    }

    private fun Document.summaryItem(heading: String): String? = selectFirst("div.post-content_item:has(h5:contains($heading))")
        ?.selectFirst("div.summary-content")
        ?.text()
        ?.takeIf(String::isNotEmpty)

    private fun Document.synopsis(): String {
        val summary = select("div.description-summary div.summary__content").lastOrNull() ?: return ""
        val root = summary.selectFirst("article") ?: summary
        val paragraphs = mutableListOf<String>()
        val inline = Element("p")

        for (node in root.childNodes()) {
            if (node is Element && node.isBlock) {
                if (node.normalName() in SYNOPSIS_END_TAGS) break
                paragraphs += inline.text()
                inline.empty()
                paragraphs += node.text()
            } else {
                inline.appendChild(node.clone())
            }
        }
        paragraphs += inline.text()
        val texts = paragraphs.filter(String::isNotEmpty)

        return texts.takeWhile { SITE_NAME !in it }.ifEmpty { texts }.joinToString("\n\n")
    }

    private fun parseStatus(status: String?): Int {
        val value = status?.lowercase() ?: return SManga.UNKNOWN

        return when {
            "andamento" in value -> SManga.ONGOING
            "complet" in value -> SManga.COMPLETED
            "pausa" in value -> SManga.ON_HIATUS
            "cancel" in value -> SManga.CANCELLED
            else -> SManga.UNKNOWN
        }
    }

    private fun Document.toSChapters(): List<SChapter> = select("div.listing-chapters-wrap div.chapter-box")
        .mapNotNull { box ->
            val link = box.selectFirst("a[href]") ?: return@mapNotNull null
            val path = link.absUrl("href").toHttpUrl().pathSegments.drop(1).filter(String::isNotEmpty)
            if (path.size < 2) return@mapNotNull null

            SChapter.create().apply {
                url = path.joinToString("/")
                name = link.text().removeSuffix(".")
                chapter_number = CHAPTER_NUMBER.find(name)?.value?.replace(',', '.')?.toFloatOrNull() ?: -1f
                date_upload = DATE_FORMAT.tryParseDate(box.selectFirst("div.chapter-date")?.text(), TIME_ZONE)
            }
        }
        .distinctBy(SChapter::url)

    override suspend fun getPageList(chapter: SChapter): List<Page> = client.get(getChapterUrl(chapter))
        .asJsoup()
        .select("div.reading-content img.wp-manga-chapter-img")
        .map { it.attr("src").trim() }
        .filter(String::isNotEmpty)
        .mapIndexed { index, url -> Page(index, imageUrl = url) }

    override fun getFilterList(data: JsonElement?): FilterList = FilterList(
        SortFilter(),
        GenreFilter(),
        GenreModeFilter(),
        StatusFilter(),
        AdultFilter(),
        AuthorFilter(),
        ArtistFilter(),
        YearFilter(),
    )

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/$MANGA_PATH/${manga.url}/"

    override fun getChapterUrl(chapter: SChapter): String = "$baseUrl/$MANGA_PATH/${chapter.url}/"

    companion object {
        private const val MANGA_PATH = "manga"
        private const val PAGE_SIZE = 24
        private const val SITE_NAME = "Manga Livre"
        private val SYNOPSIS_END_TAGS = setOf("hr", "h1", "h2", "h3", "h4", "h5", "h6")
        private val THUMBNAIL_SIZE = Regex("""-\d+x\d+(\.\w+)$""")
        private val CHAPTER_NUMBER = Regex("""\d+(?:[.,]\d+)?""")
        private val TIME_ZONE = ZoneId.of("America/Sao_Paulo")
        private val DATE_FORMAT = DateTimeFormatter.ofPattern("dd 'de' MMMM 'de' yyyy", Locale.forLanguageTag("pt-BR"))
    }
}

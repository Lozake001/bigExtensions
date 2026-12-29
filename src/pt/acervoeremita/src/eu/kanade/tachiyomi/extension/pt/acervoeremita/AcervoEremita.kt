package eu.kanade.tachiyomi.extension.pt.acervoeremita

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
import keiyoushi.utils.extractNextJsRsc
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonElement
import keiyoushi.utils.tryParse
import kotlinx.serialization.json.JsonElement
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.IOException
import kotlin.time.Instant

@Source
abstract class AcervoEremita : KeiSource() {

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(3) { it.host == baseUrl.toHttpUrl().host && !it.encodedPath.startsWith(PAGES_PATH) }

    override suspend fun getPopularManga(page: Int): MangasPage = getSearchMangaList(page, "", FilterList(SortFilter()))

    override suspend fun getLatestUpdates(page: Int): MangasPage = getSearchMangaList(page, "", FilterList(SortFilter(1)))

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val url = "$baseUrl/explore".toHttpUrl().newBuilder()
            .apply {
                query.trim().takeIf(String::isNotEmpty)?.let { addQueryParameter("q", it) }
                filters.filterIsInstance<UrlFilter>().forEach { it.addToUrl(this) }
            }
            .addQueryParameter("page", page.toString())
            .build()
        val result = fetchRsc(url.toString()).extractNextJsRsc<ExploreDto>() ?: throw IOException("Resposta inesperada do site")
        val mangas = result.works.filterNot { NOVEL_GENRE in it.categoryNames }.map(WorkDto::toSManga)

        return MangasPage(mangas, result.pagination.hasNext)
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.pathSegments.firstOrNull() != WORK_PATH) return null
        val slug = url.pathSegments.getOrNull(1)?.takeIf(String::isNotEmpty) ?: return null

        return client.get("$baseUrl/$WORK_PATH/$slug").asJsoup().toSManga(slug).apply { initialized = true }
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
            chapters = if (fetchChapters) fetchChapters(manga.url) else chapters,
        )
    }

    private fun Document.toSManga(slug: String) = SManga.create().apply {
        url = slug
        title = selectFirst("h1[data-component$=__hero__title]")?.text() ?: throw IOException("Obra não encontrada")
        thumbnail_url = selectFirst("meta[property=og:image]")?.attr("content")
        description = selectFirst("p[data-component$=__hero__description]")?.text()
        genre = select("[data-component*=__hero__category__]").joinToString(transform = Element::text)
    }

    private suspend fun fetchChapters(slug: String): List<SChapter> {
        val chapters = mutableListOf<ChapterDto>()
        var cursor: String? = null

        do {
            val url = "$baseUrl/api/work/chapters".toHttpUrl().newBuilder()
                .addQueryParameter("workSlug", slug)
                .addQueryParameter("limit", CHAPTER_PAGE_SIZE.toString())
                .addQueryParameter("order", "desc")
                .apply { cursor?.let { addQueryParameter("cursor", it) } }
                .build()
            val page = client.get(url).parseAs<ChapterListDto>()
            chapters += page.chapters
            cursor = page.pagination.nextCursor?.takeIf { page.pagination.hasMore && it != cursor }
        } while (cursor != null)

        return chapters
            .filter { it.pageCount > 0 }
            .distinctBy(ChapterDto::chapterId)
            .sortedByDescending { it.chapterNumber.toFloatOrNull() ?: -1f }
            .map { chapter ->
                SChapter.create().apply {
                    url = "$slug/read?chapter=${chapter.chapterNumber}"
                    name = chapter.name
                    chapter_number = chapter.chapterNumber.toFloatOrNull() ?: -1f
                    date_upload = Instant.tryParse(chapter.releasedAt)
                }
            }
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val reader = fetchRsc("${getChapterUrl(chapter)}&page=1").extractNextJsRsc<ReaderDto>() ?: throw IOException("Capítulo não encontrado")

        return reader.pages
            .sortedBy(PageDto::pageNumber)
            .mapIndexed { index, page -> Page(index, imageUrl = baseUrl.toHttpUrl().resolve(page.imageUrl).toString()) }
    }

    private suspend fun fetchRsc(url: String): String = client.get(url, Headers.Builder().addAll(headers).set("RSC", "1").build()).body.string()

    override val supportsFilterFetching: Boolean get() = true

    override suspend fun fetchFilterData(): JsonElement {
        val data = fetchRsc("$baseUrl/explore").extractNextJsRsc<ExploreDto>() ?: throw IOException("Filtros indisponíveis")

        return data.categories.filterNot { it.name == NOVEL_GENRE }.toJsonElement()
    }

    override fun getFilterList(data: JsonElement?): FilterList = FilterList(
        listOfNotNull(
            SortFilter(),
            data?.parseAs<List<CategoryDto>>()?.let(::CategoryFilter),
        ),
    )

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/$WORK_PATH/${manga.url}"

    override fun getChapterUrl(chapter: SChapter): String = "$baseUrl/$WORK_PATH/${chapter.url}"

    companion object {
        private const val WORK_PATH = "work"
        private const val NOVEL_GENRE = "Novel"
        private const val CHAPTER_PAGE_SIZE = 80
        private const val PAGES_PATH = "/pagesv/"
    }
}

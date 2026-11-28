package eu.kanade.tachiyomi.extension.pt.nexustoons

import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.network.rateLimit
import keiyoushi.source.KeiSource
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonElement
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

@Source
abstract class NexusToons : KeiSource() {

    private val apiUrl get() = "$baseUrl$API_PATH"

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = addInterceptor(OrionInterceptor(API_PATH))
        .rateLimit(3) { it.encodedPath.startsWith(API_PATH) }

    override suspend fun getPopularManga(page: Int): MangasPage = getMangaList(page, sortBy = "views")

    override suspend fun getLatestUpdates(page: Int): MangasPage = getMangaList(page, sortBy = "lastChapterAt")

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage = getMangaList(page, query, filters)

    private suspend fun getMangaList(
        page: Int,
        query: String = "",
        filters: FilterList = FilterList(),
        sortBy: String = "updatedAt",
    ): MangasPage {
        val urlFilters = filters.filterIsInstance<UrlFilter>()
        val excluded = filters.filterIsInstance<CategoryFilter>().flatMap(CategoryFilter::excluded)
        val url = "$apiUrl/mangas".toHttpUrl().newBuilder()
            .addQueryParameter("page", page.toString())
            .addQueryParameter("limit", PAGE_SIZE.toString())
            .apply {
                query.trim().takeIf(String::isNotEmpty)?.let { addQueryParameter("search", it) }
                if (urlFilters.isEmpty()) {
                    addQueryParameter("type", TypeFilter.TYPES.joinToString(",") { it.second })
                    addQueryParameter("categoryMode", "or")
                    addQueryParameter("sortBy", sortBy)
                    addQueryParameter("sortOrder", "desc")
                }
                urlFilters.forEach { it.addToUrl(this) }
                if (excluded.isNotEmpty()) addQueryParameter("excludeCategories", excluded.joinToString(","))
            }
            .build()
        val result = client.get(url).parseAs<MangaListDto>()

        return MangasPage(result.mangas, result.hasNextPage)
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.pathSegments.firstOrNull() !in MANGA_PATH_SEGMENTS) return null
        val slug = url.pathSegments.getOrNull(1)?.takeIf(String::isNotEmpty) ?: return null

        return getManga(slug).toSManga()
    }

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val details = getManga(manga.url.substringAfterLast('/'))

        return SMangaUpdate(manga = details.toSManga(), chapters = details.toSChapters())
    }

    private suspend fun getManga(slug: String): MangaDto = client.get("$apiUrl/manga/$slug").parseAs<MangaDto>()

    override suspend fun getPageList(chapter: SChapter): List<Page> = client.get("$apiUrl/chapter/${chapter.url.substringAfterLast('/')}")
        .parseAs<ChapterPagesDto>()
        .pages
        .sortedBy(PageDto::pageNumber)
        .mapIndexed { index, page -> Page(index, imageUrl = page.imageUrl) }

    override val supportsFilterFetching: Boolean get() = true

    override suspend fun fetchFilterData(): JsonElement = client.get("$apiUrl/categories")
        .parseAs<List<CategoryDto>>()
        .sortedBy(CategoryDto::name)
        .toJsonElement()

    override fun getFilterList(data: JsonElement?): FilterList {
        val categories = data?.parseAs<List<CategoryDto>>().orEmpty()
        val genres = categories.filter { it.type == "genre" }
        val themes = categories.filter { it.type == "theme" }

        return FilterList(
            listOfNotNull(
                SortFilter(),
                StatusFilter(),
                TypeFilter(),
                genres.takeIf(List<CategoryDto>::isNotEmpty)?.let { CategoryFilter("Gêneros", "genres", it) },
                themes.takeIf(List<CategoryDto>::isNotEmpty)?.let { CategoryFilter("Temas", "themes", it) },
                CategoryModeFilter(),
                AdultFilter(),
            ),
        )
    }

    companion object {
        private const val API_PATH = "/api"
        private const val PAGE_SIZE = 30
        private val MANGA_PATH_SEGMENTS = listOf("manga", "ler")
    }
}

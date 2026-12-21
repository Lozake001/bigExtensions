package eu.kanade.tachiyomi.extension.all.yuukomangas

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
import keiyoushi.utils.string
import keiyoushi.utils.toJsonElement
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.text.Collator

@Source
abstract class YuukoMangas : KeiSource() {

    private val siteLang get() = lang.lowercase()

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(5) { it.host == API_HOST }

    override suspend fun getPopularManga(page: Int): MangasPage = getMangaList(page, sort = SortFilter.POPULAR).toMangasPage()

    override suspend fun getLatestUpdates(page: Int): MangasPage = getMangaList(page, sort = SortFilter.UPDATED).toMangasPage()

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage = getMangaList(page, query = query.trim(), filters = filters).toMangasPage()

    private suspend fun getMangaList(
        page: Int,
        sort: String? = null,
        query: String = "",
        filters: FilterList = FilterList(),
    ): MangaListDto {
        val url = "$API_URL/source/mangas".toHttpUrl().newBuilder()
            .addQueryParameter("page", page.toString())
            .addQueryParameter("limit", PAGE_SIZE.toString())
            .addQueryParameter("lang", siteLang)
            .apply {
                sort?.let { addQueryParameter("sort", it) }
                if (query.isNotEmpty()) addQueryParameter("q", query)
                filters.filterIsInstance<UrlFilter>().forEach { it.addToUrl(this) }
            }
            .build()

        return client.get(url).parseAs()
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.host != baseUrl.toHttpUrl().host) return null
        val id = when (url.pathSegments.getOrNull(1)) {
            "manga" -> url.pathSegments.getOrNull(2)
            "chapter" -> url.queryParameter("manga")
            else -> null
        }?.takeIf(String::isNotEmpty) ?: return null

        return getManga(id).takeIf { it.language == siteLang }?.toSManga()
    }

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/$siteLang/manga/${manga.url}"

    override fun getChapterUrl(chapter: SChapter): String = "$baseUrl/$siteLang/chapter/${chapter.url}?manga=${chapter.memo[MANGA_ID_MEMO]?.string.orEmpty()}"

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val result = getManga(manga.url)

        return SMangaUpdate(
            manga = if (fetchDetails) result.toSManga() else manga,
            chapters = if (fetchChapters) result.toSChapterList() else chapters,
        )
    }

    private suspend fun getManga(id: String): MangaDto = client.get("$API_URL/source/mangas/$id").parseAs()

    override suspend fun getPageList(chapter: SChapter): List<Page> = client.get("$API_URL/source/chapters/${chapter.url}")
        .parseAs<ChapterPagesDto>()
        .pages
        .mapIndexed { index, page -> Page(index, imageUrl = page.url) }

    override val supportsFilterFetching: Boolean get() = true

    override suspend fun fetchFilterData(): JsonElement {
        val listed = client.get("$API_URL/genre/list?lang=${siteLang.substringBefore('-')}")
            .parseAs<GenreListDto>()
            .genres
        val used = (1..GENRE_SAMPLE_PAGES).flatMap { page -> getMangaList(page, sort = SortFilter.POPULAR).genres }

        return (listed + used)
            .filterNot { it.all(Char::isDigit) }
            .distinctBy(String::lowercase)
            .sortedWith(Collator.getInstance())
            .toJsonElement()
    }

    override fun getFilterList(data: JsonElement?): FilterList = FilterList(
        listOfNotNull(
            SortFilter(),
            data?.parseAs<List<String>>()?.let(::GenreFilter),
        ),
    )

    companion object {
        private const val API_HOST = "api.yuukomangas.com"
        private const val API_URL = "https://$API_HOST"
        private const val PAGE_SIZE = 50
        private const val GENRE_SAMPLE_PAGES = 4
    }
}

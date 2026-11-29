package eu.kanade.tachiyomi.extension.pt.manhq

import eu.kanade.tachiyomi.source.model.Filter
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
import keiyoushi.utils.firstInstanceOrNull
import keiyoushi.utils.parseAs
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import kotlin.time.Duration.Companion.seconds

@Source
abstract class ManHQ : KeiSource() {

    private val apiUrl get() = baseUrl.replace("://", "://api.")

    private var catalogCursor: String? = null

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(3, 2.seconds) { it.host.startsWith("api.") }

    override suspend fun getPopularManga(page: Int): MangasPage = getDiscoverList("popular", "")

    override suspend fun getLatestUpdates(page: Int): MangasPage {
        val cursor = catalogCursor.takeIf { page > 1 }
        if (page > 1 && cursor == null) return MangasPage(emptyList(), false)

        val url = "$apiUrl/catalog/series".toHttpUrl().newBuilder()
            .addQueryParameter("limit", PAGE_SIZE.toString())
            .apply { cursor?.let { addQueryParameter("cursor", it) } }
            .build()
        val result = client.get(url).parseAs<SeriesListDto>()
        catalogCursor = result.nextCursor

        return MangasPage(result.items.toSMangas(""), result.nextCursor != null)
    }

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val type = filters.firstInstanceOrNull<TypeFilter>()?.selected.orEmpty()
        val text = query.trim()
        if (text.isEmpty()) {
            return getDiscoverList(filters.firstInstanceOrNull<ListFilter>()?.selected ?: "popular", type)
        }

        val url = "$apiUrl/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", text)
            .addQueryParameter("page", page.toString())
            .addQueryParameter("limit", PAGE_SIZE.toString())
            .build()
        val result = client.get(url).parseAs<SeriesListDto>()

        return MangasPage(result.items.toSMangas(type), result.hasMore)
    }

    private suspend fun getDiscoverList(list: String, type: String): MangasPage {
        val url = "$apiUrl/discover/$list".toHttpUrl().newBuilder()
            .addQueryParameter("limit", DISCOVER_SIZE.toString())
            .apply { if (type.isNotEmpty()) addQueryParameter("workType", type) }
            .build()
        val entries = client.get(url).parseAs<List<SeriesEntryDto>>()

        return MangasPage(entries.toSMangas(type), false)
    }

    private fun List<SeriesEntryDto>.toSMangas(type: String): List<SManga> = filter {
        it.workType != NOVEL && (type.isEmpty() || it.workType == type)
    }.map { it.toSManga(apiUrl) }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.pathSegments.firstOrNull() !in SERIES_PATH_SEGMENTS) return null
        val id = url.pathSegments.getOrNull(1)?.takeIf(String::isNotEmpty) ?: return null

        return getSeries(id, chapters = false).takeIf { it.workType != NOVEL }?.toSManga(apiUrl)
    }

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val series = getSeries(manga.url.substringAfterLast('/'), chapters = true)

        return SMangaUpdate(manga = series.toSManga(apiUrl), chapters = series.toSChapters())
    }

    private suspend fun getSeries(id: String, chapters: Boolean): SeriesDto {
        val url = "$apiUrl/series/$id".toHttpUrl().newBuilder()
            .addQueryParameter("chapters", chapters.toString())
            .build()

        return client.get(url).parseAs<SeriesDto>()
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val id = chapter.url.substringAfterLast('/')
        val info = client.get("$apiUrl/read/$id/info").parseAs<ChapterInfoDto>()
        if (info.type == NOVEL) throw Exception("Capítulos de novel não são suportados")

        return List(info.pageCount) { index -> Page(index, imageUrl = "$apiUrl/read/$id/page/${index + 1}") }
    }

    override fun getFilterList(data: JsonElement?): FilterList = FilterList(
        Filter.Header("A lista é ignorada na busca por texto"),
        ListFilter(),
        TypeFilter(),
    )

    companion object {
        private const val PAGE_SIZE = 30
        private const val DISCOVER_SIZE = 50
        private const val NOVEL = "novel"
        private val SERIES_PATH_SEGMENTS = listOf("serie", "reader")
    }
}

package eu.kanade.tachiyomi.extension.pt.auratoons

import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.source.KeiSource
import keiyoushi.utils.extractNextJs
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonElement
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException

@Source
abstract class AuraToons : KeiSource() {

    private val rscHeaders by lazy { headersBuilder().set("RSC", "1").build() }

    override suspend fun getPopularManga(page: Int) = getCatalog(page, "", FilterList(), "views", "desc")

    override suspend fun getLatestUpdates(page: Int) = getCatalog(page, "", FilterList(), "updatedAt", "desc")

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList) = getCatalog(page, query, filters, filters.sortBy, filters.sortDir)

    private suspend fun getCatalog(page: Int, query: String, filters: FilterList, sortBy: String, sortDir: String): MangasPage {
        val catalogFilters = filters.toCatalogFilters()
        val parameters = listOf(
            "status" to catalogFilters.status.joinToString(","),
            "types" to catalogFilters.types.joinToString(","),
            "genres" to catalogFilters.genres.joinToString(","),
            "themes" to catalogFilters.themes.joinToString(","),
            "mode" to catalogFilters.categoryMode,
            "yearFrom" to catalogFilters.yearFrom,
            "yearTo" to catalogFilters.yearTo,
            "chMin" to catalogFilters.chaptersMin,
            "chMax" to catalogFilters.chaptersMax,
            "adult" to catalogFilters.adult,
            "q" to query.trim(),
            "sort" to sortBy,
            "dir" to sortDir,
            "page" to page.toString(),
        )
        val url = "$baseUrl/api/biblioteca".toHttpUrl().newBuilder()
            .apply {
                parameters.forEach { (key, value) ->
                    if (value.isNotEmpty()) addQueryParameter(key, value)
                }
            }
            .build()

        return client.get(url).parseAs<CatalogResponseDto>().toMangasPage(page, baseUrl)
    }

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val detail = getMangaDetail(manga.url) ?: throw IOException("Obra não encontrada")
        return SMangaUpdate(
            manga = detail.manga.toSManga(baseUrl),
            chapters = detail.toSChapterList(manga.url),
        )
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.host != baseUrl.toHttpUrl().host || url.pathSegments.firstOrNull() != "manga") return null
        val slug = url.pathSegments.getOrNull(1)?.takeIf(String::isNotEmpty) ?: return null
        return getMangaDetail("/manga/$slug")?.manga?.toSManga(baseUrl)
    }

    private suspend fun getMangaDetail(mangaUrl: String): MangaDetailDto? = client.get(baseUrl + mangaUrl, rscHeaders).extractNextJs<MangaDetailDto>()

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val url = "$baseUrl/api/nxtoons/chapter-pages".toHttpUrl().newBuilder()
            .addQueryParameter("chapterId", chapter.url.substringAfterLast('/'))
            .addQueryParameter("mangaSlug", chapter.url.substringAfter("/manga/").substringBefore('/'))
            .build()
        val result = client.get(url, ensureSuccess = false).parseAs<ChapterPagesDto>()
        result.gateMessage?.let { throw IOException(it) }
        return result.toPageList(baseUrl)
    }

    override val supportsFilterFetching = true

    override suspend fun fetchFilterData(): JsonElement = getCatalogBundle().extractFilterData().toJsonElement()

    override fun getFilterList(data: JsonElement?): FilterList = buildFilterList(data?.parseAs<FilterDataDto>())

    private suspend fun getCatalogBundle(): String {
        val document = client.get("$baseUrl/biblioteca").asJsoup()
        val bundleUrl = document.selectFirst("script[src*=/app/biblioteca/page-]")
            ?.absUrl("src")
            ?.takeIf(String::isNotEmpty)
            ?: throw IOException("Bundle da biblioteca não encontrado")
        return client.get(bundleUrl).use { it.body.string() }
    }

    private fun String.extractFilterData(): FilterDataDto {
        val groups = OPTION_LIST_REGEX.findAll(this)
            .map { list ->
                OPTION_REGEX.findAll(list.value).map { option ->
                    FilterOptionDto(
                        label = option.groupValues[1].decodeJsString(),
                        value = option.groupValues[2].decodeJsString(),
                    )
                }.toList()
            }
            .filter { it.size > 10 }
            .sortedByDescending { it.size }
            .toList()
        return FilterDataDto(
            genres = groups.getOrElse(0) { emptyList() },
            themes = groups.getOrElse(1) { emptyList() },
        )
    }

    private fun String.decodeJsString(): String = "\"${replace(JS_HEX_ESCAPE_REGEX) { "\\u00${it.groupValues[1]}" }}\"".parseAs()

    companion object {
        private val OPTION_LIST_REGEX = Regex("""\[(?:\{label:"(?:\\.|[^"\\])*",value:"(?:\\.|[^"\\])*"\},?)+\]""")
        private val OPTION_REGEX = Regex("""\{label:"((?:\\.|[^"\\])*)",value:"((?:\\.|[^"\\])*)"\}""")
        private val JS_HEX_ESCAPE_REGEX = Regex("""\\x([0-9a-fA-F]{2})""")
    }
}

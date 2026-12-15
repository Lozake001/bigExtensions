package eu.kanade.tachiyomi.extension.en.onisaga

import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import keiyoushi.lib.webviewfetch.WebViewFetchInterceptor
import keiyoushi.network.get
import keiyoushi.network.post
import keiyoushi.network.rateLimit
import keiyoushi.source.KeiSource
import keiyoushi.utils.extractNextJs
import keiyoushi.utils.firstInstanceOrNull
import keiyoushi.utils.parseAs
import keiyoushi.utils.string
import keiyoushi.utils.toJsonElement
import keiyoushi.utils.toJsonRequestBody
import keiyoushi.utils.toJsonString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.jsoup.nodes.Document
import java.util.concurrent.ConcurrentHashMap

@Source
abstract class OniSaga : KeiSource() {

    private val apiUrl get() = "$baseUrl/api/rpc"

    private val allLanguages get() = lang == "all"

    private val cursors = ConcurrentHashMap<String, String>()

    override fun OkHttpClient.Builder.configureClient() = apply {
        interceptors().removeAll { it.javaClass.simpleName == "CloudflareInterceptor" }
        addInterceptor(WebViewFetchInterceptor())
        rateLimit(3) { it.host == baseUrl.toHttpUrl().host }
    }

    override suspend fun getPopularManga(page: Int): MangasPage {
        val mangas = client.get(baseUrl).asJsoup()
            .select("section:has(#trending-title) ol li a[href^=/title/]")
            .map { link ->
                val slug = link.attr("href").substringAfterLast('/')
                SManga.create().apply {
                    url = "/title/$slug"
                    title = link.text()
                    thumbnail_url = coverUrl(slug)
                    memo = buildJsonObject { put(SLUG_MEMO, slug) }
                }
            }

        return MangasPage(mangas, false)
    }

    override suspend fun getLatestUpdates(page: Int): MangasPage = browse(page, FilterList().toBrowseRequest("", "updated"))

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val text = query.trim()
        val defaultSort = if (text.isEmpty()) "updated" else "relevance"

        return browse(page, filters.toBrowseRequest(text, defaultSort))
    }

    private fun FilterList.toBrowseRequest(query: String, defaultSort: String) = BrowseRequestDto(
        sort = firstInstanceOrNull<SortFilter>()?.selected ?: defaultSort,
        medium = listOf(MEDIUM_COMIC),
        languages = listOf(lang).takeUnless { allLanguages },
        readable = true,
        limit = PAGE_SIZE,
        q = query.ifEmpty { null },
        origin = firstInstanceOrNull<OriginFilter>()?.selected,
        status = firstInstanceOrNull<StatusFilter>()?.selected,
        demographic = firstInstanceOrNull<DemographicFilter>()?.selected,
        form = firstInstanceOrNull<FormatFilter>()?.selected,
        year = YearDto(
            from = firstInstanceOrNull<YearFromFilter>()?.state?.trim()?.toIntOrNull(),
            to = firstInstanceOrNull<YearToFilter>()?.state?.trim()?.toIntOrNull(),
        ).takeIf { it.from != null || it.to != null },
        genres = firstInstanceOrNull<GenreFilter>()?.toTerms(),
        themes = firstInstanceOrNull<ThemeFilter>()?.toTerms(),
    )

    private suspend fun browse(page: Int, request: BrowseRequestDto): MangasPage {
        val signature = request.toJsonString()
        if (page > 1) {
            request.cursor = cursors["$page$signature"] ?: return MangasPage(emptyList(), false)
        }

        val result = rpc<BrowseRequestDto, BrowseResultDto>("catalog/browse", request)
        val nextCursor = result.nextCursor
        nextCursor?.let { cursors["${page + 1}$signature"] = it }

        return MangasPage(result.items.map { it.toSManga() }, nextCursor != null)
    }

    private suspend inline fun <reified T, reified R> rpc(procedure: String, input: T): R {
        val rpcHeaders = headersBuilder()
            .set("Accept", "application/json")
            .set("Origin", baseUrl)
            .build()

        return client.post("$apiUrl/$procedure", rpcHeaders, RpcDto(input).toJsonRequestBody())
            .parseAs<RpcDto<R>>()
            .json
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.pathSegments.firstOrNull() !in MANGA_PATH_SEGMENTS) return null
        val slug = url.pathSegments.getOrNull(1)?.takeIf(String::isNotEmpty) ?: return null
        val manga = SManga.create().apply {
            this.url = "/title/$slug"
            memo = buildJsonObject { put(SLUG_MEMO, slug) }
        }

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
        val slug = manga.slug()
        val document = client.get(getMangaUrl(manga)).asJsoup()
        val workId = document.extractNextJs<WorkRefDto>()?.workId ?: manga.memo[WORK_ID_MEMO]?.string

        val updatedManga = if (fetchDetails) document.toSManga(slug, workId) else manga
        val updatedChapters = if (fetchChapters) {
            val languages = if (allLanguages) document.chapterLanguages() else listOf(lang)
            getChapterList(slug, workId ?: throw Exception("Could not find the title id"), languages)
        } else {
            chapters
        }

        return SMangaUpdate(updatedManga, updatedChapters)
    }

    private fun Document.toSManga(slug: String, workId: String?): SManga {
        val work = select("script[type=application/ld+json]").firstNotNullOfOrNull { script ->
            runCatching { script.data().parseAs<WorkLdDto>() }.getOrNull()?.takeIf { it.isWork }
        }
        val statusText = selectFirst("span:matchesOwn(^(Publishing|Publication .+)$)")?.ownText().orEmpty()

        return SManga.create().apply {
            url = "/title/$slug"
            title = work?.name ?: selectFirst("h1")!!.text()
            thumbnail_url = work?.image ?: coverUrl(slug)
            author = work?.authors
            artist = work?.artists
            genre = work?.genres
            description = work?.fullDescription
            status = when {
                statusText == "Publishing" -> SManga.ONGOING
                statusText.endsWith("finished") -> SManga.COMPLETED
                statusText.endsWith("hiatus") -> SManga.ON_HIATUS
                statusText.endsWith("cancelled") -> SManga.CANCELLED
                else -> SManga.UNKNOWN
            }
            memo = buildJsonObject {
                put(SLUG_MEMO, slug)
                workId?.let { put(WORK_ID_MEMO, it) }
            }
        }
    }

    private fun Document.chapterLanguages(): List<String> {
        val selected = extractNextJs<LanguageSelectDto> {
            it is JsonObject && it["label"] == JsonPrimitive(LANGUAGE_SELECT_LABEL) && "options" in it
        }

        return selected?.options?.map { it.value }
            ?: listOfNotNull(extractNextJs<UnitListDto>()?.scope?.language)
                .ifEmpty { throw Exception("Could not find the chapter languages") }
    }

    private suspend fun getChapterList(slug: String, workId: String, languages: List<String>): List<SChapter> = languages
        .flatMap { language -> getUnits(workId, language).map { it to language } }
        .sortedByDescending { (unit, _) -> unit.order }
        .mapNotNull { (unit, language) -> unit.toSChapter(slug, language.takeIf { allLanguages }) }

    private suspend fun getUnits(workId: String, language: String): List<ChapterDto> {
        val units = mutableListOf<ChapterDto>()
        var cursor: String? = null

        do {
            val result = rpc<ChapterIndexRequestDto, ChapterIndexDto>(
                "chapters/index",
                ChapterIndexRequestDto(workId, language, "desc", CHAPTER_PAGE_SIZE, cursor),
            )
            units += result.items
            cursor = result.nextCursor
        } while (cursor != null)

        return units
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val manifest = client.get(getChapterUrl(chapter)).extractNextJs<ManifestDto>()
            ?: throw Exception("Could not find the chapter pages")

        return manifest.pages
            .sortedBy { it.ord }
            .mapIndexed { index, page -> Page(index, imageUrl = page.url) }
    }

    override val supportsFilterFetching: Boolean get() = true

    override suspend fun fetchFilterData(): JsonElement {
        val terms = rpc<EmptyDto, List<TermDto>>("catalog/taxonomy", EmptyDto())
        val genres = terms.filter { it.group == "genre" }
        val themes = terms.filter { it.group == "theme" }.sortedByDescending(TermDto::count).take(THEME_LIMIT)

        return (genres + themes).toJsonElement()
    }

    override fun getFilterList(data: JsonElement?): FilterList {
        val terms = data?.parseAs<List<TermDto>>().orEmpty()
        val genres = terms.filter { it.group == "genre" }
        val themes = terms.filter { it.group == "theme" }.sortedBy(TermDto::name)

        return FilterList(
            listOfNotNull(
                SortFilter(),
                OriginFilter(),
                StatusFilter(),
                DemographicFilter(),
                FormatFilter(),
                YearFromFilter(),
                YearToFilter(),
                genres.takeIf(List<TermDto>::isNotEmpty)?.let(::GenreFilter),
                themes.takeIf(List<TermDto>::isNotEmpty)?.let(::ThemeFilter),
            ),
        )
    }

    private fun SManga.slug(): String = memo[SLUG_MEMO]?.string ?: url.trimEnd('/').substringAfterLast('/')

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/title/${manga.slug()}"

    override fun getChapterUrl(chapter: SChapter): String = baseUrl + chapter.url

    companion object {
        private const val SLUG_MEMO = "slug"
        private const val WORK_ID_MEMO = "workId"
        private const val MEDIUM_COMIC = "comic"
        private const val LANGUAGE_SELECT_LABEL = "Release language"
        private const val PAGE_SIZE = 40
        private const val CHAPTER_PAGE_SIZE = 200
        private const val THEME_LIMIT = 60
        private val MANGA_PATH_SEGMENTS = listOf("title", "read")
    }
}

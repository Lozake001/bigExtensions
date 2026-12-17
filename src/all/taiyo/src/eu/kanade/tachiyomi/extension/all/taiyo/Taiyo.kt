package eu.kanade.tachiyomi.extension.all.taiyo

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.network.post
import keiyoushi.network.rateLimit
import keiyoushi.source.KeiSource
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonRequestBody
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import kotlin.time.Duration.Companion.minutes

@Source
abstract class Taiyo : KeiSource() {

    private val allLanguages get() = lang == "all"

    private val apiLang get() = lang.lowercase().replace('-', '_')

    @OptIn(ExperimentalSerializationApi::class)
    private val requestJson = Json {
        explicitNulls = false
        encodeDefaults = false
    }

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(SEARCH_PERMITS, 1.minutes) { it.host == API_HOST && it.encodedPath == SEARCH_PATH }
        .rateLimit(3) { it.host == API_HOST }

    override suspend fun getPopularManga(page: Int): MangasPage = search(page, hasChaptersOnly = allLanguages)

    override suspend fun getLatestUpdates(page: Int): MangasPage {
        val url = "$API_URL/chapters/latest/medias".toHttpUrl().newBuilder()
            .addQueryParameter("page", page.toString())
            .addQueryParameter("perPage", PAGE_SIZE.toString())
            .addQueryParameter("contentRating", DEFAULT_RATINGS_QUERY)
            .addQueryParameter("chaptersPerMedia", if (allLanguages) "1" else "20")
            .build()
        val response = client.get(url).parseAs<PagedEnvelopeDto<LatestMediaDto>>()
        val mangas = response.data
            .filter { media ->
                media.chapters.any { chapter ->
                    !chapter.isExternal && (allLanguages || chapter.language.equals(apiLang, ignoreCase = true))
                }
            }
            .mapNotNull(LatestMediaDto::toSManga)

        return MangasPage(mangas, response.meta.hasNextPage())
    }

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage = search(page, query, filters)

    private suspend fun search(
        page: Int,
        query: String = "",
        filters: FilterList = FilterList(),
        hasChaptersOnly: Boolean = false,
    ): MangasPage {
        val searchFilters = filters.filterIsInstance<SearchFilter>()
        val builder = SearchFilterBuilder(hasChaptersOnly = hasChaptersOnly)
        searchFilters.forEach { it.applyTo(builder) }
        val payload = builder.toRequest(
            query = query.trim().take(MAX_QUERY_LENGTH),
            page = page,
            perPage = PAGE_SIZE,
            apiLang = apiLang.takeIf { !allLanguages },
            defaultRatings = ContentRatingFilter.DEFAULTS,
            hasFilters = searchFilters.isNotEmpty(),
        )
        val result = client.post("$API_URL$SEARCH_PATH", payload.toJsonRequestBody(requestJson))
            .parseAs<PagedEnvelopeDto<SearchMediaDto>>()

        return MangasPage(
            mangas = result.data.mapNotNull(SearchMediaDto::toSManga),
            hasNextPage = result.data.isNotEmpty() && result.meta.hasNextPage(SEARCH_MAX_RESULTS),
        )
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.host != baseUrl.toHttpUrl().host) return null
        val segment = url.pathSegments.firstOrNull() ?: return null
        val id = url.pathSegments.getOrNull(1)?.lowercase()?.takeIf(UUID_REGEX::matches) ?: return null

        return when (segment) {
            "media" -> client.get("$API_URL/medias/$id", ensureSuccess = false).use { response ->
                if (!response.isSuccessful) return null
                response.parseAs<EnvelopeDto<MediaDetailsDto>>().data.toSManga(apiLang)
            }
            "chapters", "chapter" -> {
                val mediaId = client.get("$API_URL/chapters/$id", ensureSuccess = false).use { response ->
                    if (!response.isSuccessful) return null
                    response.parseAs<EnvelopeDto<ChapterDetailsDto>>().data.mediaId
                }

                getMangaDetails(mediaId)
            }
            else -> null
        }
    }

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/media/${manga.url}"

    override fun getChapterUrl(chapter: SChapter): String = "$baseUrl/chapters/${chapter.url}"

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = coroutineScope {
        val details = if (fetchDetails) async { getMangaDetails(manga.url) } else null
        val chapterList = if (fetchChapters) async { getChapterList(manga.url) } else null

        SMangaUpdate(
            manga = details?.await() ?: manga,
            chapters = chapterList?.await() ?: chapters,
        )
    }

    private suspend fun getMangaDetails(id: String): SManga = client.get("$API_URL/medias/$id")
        .parseAs<EnvelopeDto<MediaDetailsDto>>()
        .data
        .toSManga(apiLang)

    private suspend fun getChapterList(id: String): List<SChapter> {
        val result = mutableListOf<SChapter>()
        var page = 1
        do {
            val url = "$API_URL/medias/$id/chapters".toHttpUrl().newBuilder()
                .addQueryParameter("page", page.toString())
                .addQueryParameter("perPage", CHAPTER_PAGE_SIZE.toString())
                .addQueryParameter("contentRating", ALL_RATINGS_QUERY)
                .addQueryParameter("sort", "number")
                .addQueryParameter("order", "desc")
                .apply {
                    if (!allLanguages) addQueryParameter("language", apiLang)
                }
                .build()
            val parsed = client.get(url, ensureSuccess = false).parseOrEmpty<PagedEnvelopeDto<ChapterDto>>()
                ?: return emptyList()
            result += parsed.data
                .filter { !it.isExternal && it.flag != "LOCKED" }
                .map { it.toSChapter(apiLang, allLanguages) }
            page++
        } while (parsed.meta.hasNextPage())

        return result
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val parsed = client.get("$API_URL/chapters/${chapter.url}", ensureSuccess = false)
            .parseOrEmpty<EnvelopeDto<ChapterDetailsDto>>()
            ?: return emptyList()

        return parsed.data.pages.orEmpty().mapIndexed { index, page ->
            Page(index, imageUrl = page.url)
        }
    }

    override fun getFilterList(data: JsonElement?): FilterList = FilterList(
        buildList<Filter<*>> {
            add(SortFilter())
            add(ContentRatingFilter())
            add(TypeFilter())
            add(StatusFilter())
            add(DemographicFilter())
            add(OriginFilter())
            if (allLanguages) add(LanguageFilter())
            add(GenreFilter())
            add(FormatFilter())
            add(TagModeFilter())
            add(YearFilter())
            if (allLanguages) add(HasChaptersFilter())
        },
    )

    private inline fun <reified T> Response.parseOrEmpty(): T? {
        if (code == HTTP_UNAVAILABLE_FOR_LEGAL_REASONS) {
            close()
            return null
        }
        if (!isSuccessful) {
            val statusCode = code
            close()
            throw IOException("HTTP error $statusCode")
        }

        return parseAs()
    }

    companion object {
        private const val API_HOST = "api.taiyo.moe"
        private const val API_URL = "https://$API_HOST"
        private const val SEARCH_PATH = "/medias/search"
        private const val SEARCH_PERMITS = 50
        private const val SEARCH_MAX_RESULTS = 1000
        private const val PAGE_SIZE = 25
        private const val CHAPTER_PAGE_SIZE = 100
        private const val MAX_QUERY_LENGTH = 200
        private const val HTTP_UNAVAILABLE_FOR_LEGAL_REASONS = 451
        private val DEFAULT_RATINGS_QUERY = ContentRatingFilter.DEFAULTS.joinToString(",")
        private val ALL_RATINGS_QUERY = ContentRatingFilter.ALL.joinToString(",")
        private val UUID_REGEX = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    }
}

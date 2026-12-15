package eu.kanade.tachiyomi.extension.all.mangadex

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
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonElement
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import okhttp3.CacheControl
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import kotlin.time.Duration.Companion.minutes

@Source
abstract class MangaDex : KeiSource() {

    private val apiLang get() = lang.lowercase()

    private val allLanguages get() = lang == "all"

    private fun HttpUrl.Builder.addLanguageFilter(parameter: String) = apply {
        if (!allLanguages) addQueryParameter(parameter, apiLang)
    }

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(AT_HOME_PERMITS, 1.minutes) { it.isAtHome() }
        .rateLimit(3) { it.host == API_HOST }

    private fun HttpUrl.isAtHome() = host == API_HOST && encodedPath.startsWith(AT_HOME_PATH)

    override fun Headers.Builder.configureHeaders(): Headers.Builder = set("User-Agent", USER_AGENT)

    override suspend fun getPopularManga(page: Int): MangasPage = getMangaList(page)

    override suspend fun getLatestUpdates(page: Int): MangasPage {
        val chapterUrl = "$API_URL/chapter".toHttpUrl().newBuilder()
            .addQueryParameter("limit", LATEST_SIZE.toString())
            .addQueryParameter("offset", ((page - 1) * LATEST_SIZE).toString())
            .addLanguageFilter("translatedLanguage[]")
            .addQueryParameter("order[readableAt]", "desc")
            .addQueryParameter("includeFutureUpdates", "0")
            .addQueryParameter("includeExternalUrl", "0")
            .addQueryParameter("includeEmptyPages", "0")
            .apply { ContentRatingFilter.DEFAULTS.forEach { addQueryParameter("contentRating[]", it) } }
            .build()
        val chapters = client.get(chapterUrl).parseAs<ChapterListDto>()
        val ids = chapters.mangaIds(System.currentTimeMillis())
        if (ids.isEmpty()) return MangasPage(emptyList(), chapters.hasNextPage)

        val mangaUrl = "$API_URL/manga".toHttpUrl().newBuilder()
            .addQueryParameter("limit", LATEST_SIZE.toString())
            .addQueryParameter("includes[]", "cover_art")
            .apply {
                ContentRatingFilter.RATINGS.forEach { addQueryParameter("contentRating[]", it.second) }
                ids.forEach { addQueryParameter("ids[]", it) }
            }
            .build()
        val mangas = client.get(mangaUrl).parseAs<MangaListDto>().associateById()

        return MangasPage(ids.mapNotNull { mangas[it]?.toSManga(apiLang) }, chapters.hasNextPage)
    }

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage = getMangaList(page, query, filters)

    private suspend fun getMangaList(page: Int, query: String = "", filters: FilterList = FilterList()): MangasPage {
        val urlFilters = filters.filterIsInstance<UrlFilter>()
        val url = "$API_URL/manga".toHttpUrl().newBuilder()
            .addQueryParameter("limit", PAGE_SIZE.toString())
            .addQueryParameter("offset", ((page - 1) * PAGE_SIZE).toString())
            .addQueryParameter("includes[]", "cover_art")
            .addLanguageFilter("availableTranslatedLanguage[]")
            .addQueryParameter("hasAvailableChapters", "true")
            .apply {
                query.trim().takeIf(String::isNotEmpty)?.let { addQueryParameter("title", it) }
                if (urlFilters.isEmpty()) {
                    ContentRatingFilter.DEFAULTS.forEach { addQueryParameter("contentRating[]", it) }
                    addQueryParameter("order[followedCount]", "desc")
                }
                urlFilters.forEach { it.addToUrl(this) }
            }
            .build()
        val result = client.get(url).parseAs<MangaListDto>()

        return MangasPage(result.toSMangas(apiLang), result.hasNextPage)
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.pathSegments.firstOrNull() != "title") return null
        val id = url.pathSegments.getOrNull(1)?.lowercase()?.takeIf(UUID_REGEX::matches) ?: return null

        return getMangaDetails(id)
    }

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/title/${manga.url}"

    override fun getChapterUrl(chapter: SChapter): String = "$baseUrl/chapter/${chapter.url}"

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = coroutineScope {
        val details = async { if (fetchDetails) getMangaDetails(manga.url) else manga }
        val chapterList = async { if (fetchChapters) getChapterList(manga.url) else chapters }

        SMangaUpdate(manga = details.await(), chapters = chapterList.await())
    }

    private suspend fun getMangaDetails(id: String): SManga {
        val url = "$API_URL/manga/$id".toHttpUrl().newBuilder()
            .addQueryParameter("includes[]", "cover_art")
            .addQueryParameter("includes[]", "author")
            .addQueryParameter("includes[]", "artist")
            .build()

        return client.get(url).parseAs<MangaResponseDto>().data.toSMangaDetails(apiLang)
    }

    private suspend fun getChapterList(id: String): List<SChapter> {
        val now = System.currentTimeMillis()
        val result = mutableListOf<SChapter>()
        var offset = 0
        do {
            val url = "$API_URL/manga/$id/feed".toHttpUrl().newBuilder()
                .addQueryParameter("limit", FEED_SIZE.toString())
                .addQueryParameter("offset", offset.toString())
                .addLanguageFilter("translatedLanguage[]")
                .addQueryParameter("order[volume]", "desc")
                .addQueryParameter("order[chapter]", "desc")
                .addQueryParameter("includes[]", "scanlation_group")
                .addQueryParameter("includeFutureUpdates", "0")
                .apply { ContentRatingFilter.RATINGS.forEach { addQueryParameter("contentRating[]", it.second) } }
                .build()
            val feed = client.get(url).parseAs<ChapterListDto>()
            result += feed.toSChapters(now, allLanguages)
            offset += FEED_SIZE
        } while (feed.hasNextPage)

        return if (allLanguages) result.interleaveLanguages() else result
    }

    private fun List<SChapter>.interleaveLanguages(): List<SChapter> {
        val queues = groupBy { it.memo }.values.map { ArrayDeque(it) }

        return List(size) {
            queues.filter { it.isNotEmpty() }.maxBy { it.first().chapter_number }.removeFirst()
        }
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> = client
        .get("$API_URL$AT_HOME_PATH/${chapter.url}", CacheControl.FORCE_NETWORK)
        .parseAs<AtHomeDto>()
        .imageUrls
        .mapIndexed { index, imageUrl -> Page(index, imageUrl = imageUrl) }

    override val supportsFilterFetching: Boolean get() = true

    override suspend fun fetchFilterData(): JsonElement = client.get("$API_URL/manga/tag")
        .parseAs<TagListDto>()
        .data
        .sortedBy(TagDto::name)
        .toJsonElement()

    override fun getFilterList(data: JsonElement?): FilterList {
        val tags = data?.parseAs<List<TagDto>>().orEmpty()
        val tagFilters = TAG_GROUPS.mapNotNull { (name, group) ->
            tags.filter { it.group == group }.takeIf(List<TagDto>::isNotEmpty)?.let { TagFilter(name, it) }
        }

        return FilterList(
            buildList<Filter<*>> {
                add(SortFilter())
                add(ContentRatingFilter())
                add(StatusFilter())
                add(DemographicFilter())
                add(OriginalLanguageFilter())
                addAll(tagFilters)
                add(TagModeFilter("Included tags mode", "includedTagsMode", 0))
                add(TagModeFilter("Excluded tags mode", "excludedTagsMode", 1))
            },
        )
    }

    companion object {
        private const val API_HOST = "api.mangadex.org"
        private const val API_URL = "https://$API_HOST"
        private const val AT_HOME_PATH = "/at-home/server"
        private const val AT_HOME_PERMITS = 40
        private const val USER_AGENT = "MangaDexExtension/1.6 (Android)"
        private const val PAGE_SIZE = 20
        private const val LATEST_SIZE = 100
        private const val FEED_SIZE = 500
        private val UUID_REGEX = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        private val TAG_GROUPS = listOf(
            "Format" to "format",
            "Genre" to "genre",
            "Theme" to "theme",
            "Content" to "content",
        )
    }
}

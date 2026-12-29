package eu.kanade.tachiyomi.extension.en.mangafire

import androidx.preference.MultiSelectListPreference
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import eu.kanade.tachiyomi.source.ConfigurableSource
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
import keiyoushi.utils.getPreferences
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonElement
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response

@Source
abstract class MangaFire :
    KeiSource(),
    ConfigurableSource {

    private val langCode: String
        get() = when (lang) {
            "es-419" -> "es-la"
            "pt-BR" -> "pt-br"
            else -> lang
        }

    private val allLanguages: Boolean
        get() = lang == "all"

    override fun OkHttpClient.Builder.configureClient() = apply {
        rateLimit(2)
        addInterceptor(VrfSigner().interceptor())
        addInterceptor(ChallengeSolverInterceptor({ client.cookieJar }, { solveCaptcha }))
    }

    override fun Headers.Builder.configureHeaders() = apply {
        set("Accept", "application/json")
    }

    private val preferences = getPreferences()

    override suspend fun getPopularManga(page: Int): MangasPage {
        val url = "$baseUrl/api/v2/titles".toHttpUrl().newBuilder().apply {
            addQueryParameter("order[views_30d]", "desc")
            addLanguageFilter()
            addQueryParameter("page", page.toString())
            addQueryParameter("limit", "50")
            ContentRatingFilter(contentRating).addToUri(this)
        }.build()
        return client.get(url).use { response ->
            parseMangaList(response)
        }
    }

    override suspend fun getLatestUpdates(page: Int): MangasPage {
        val url = "$baseUrl/api/v2/titles".toHttpUrl().newBuilder().apply {
            addQueryParameter("order[chapter_updated_at]", "desc")
            addLanguageFilter()
            addQueryParameter("page", page.toString())
            addQueryParameter("limit", "50")
            ContentRatingFilter(contentRating).addToUri(this)
        }.build()
        return client.get(url).use { response ->
            parseMangaList(response)
        }
    }

    private fun parseMangaList(response: Response): MangasPage {
        val data = response.parseAs<ApiResponse<MangaDto>>()
        val mangas = data.data.map { it.toSManga() }
        return MangasPage(mangas, data.meta?.hasMore ?: false)
    }

    private val authorTagCache = object : LinkedHashMap<String, TagDto?>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TagDto?>?) = size > 20
    }

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val authorQuery = filters.firstInstanceOrNull<AuthorFilter>()?.state.orEmpty().trim()
        var authorTag: TagDto? = null

        if (authorQuery.isNotBlank()) {
            authorTag = authorTagCache.getOrPut(authorQuery) {
                val tagUrl = "$baseUrl/api/v2/tags".toHttpUrl().newBuilder().apply {
                    addQueryParameter("keyword", authorQuery)
                }.build()
                val tags = client.get(tagUrl).parseAs<TagResponse>()
                tags.data.firstOrNull { it.type == "author" || it.type == "artist" }
            }

            if (authorTag == null) {
                return MangasPage(emptyList(), false)
            }
        }

        val url = "$baseUrl/api/v2/titles".toHttpUrl().newBuilder().apply {
            if (query.isNotBlank()) {
                addQueryParameter("keyword", query.trim())
            }
            addLanguageFilter()
            addQueryParameter("page", page.toString())
            addQueryParameter("limit", "50")

            authorTag?.let { addQueryParameter("${it.type}s[]", it.id.toString()) }

            filters
                .filterIsInstance<UriFilter>()
                .forEach { it.addToUri(this) }
        }.build()

        return client.get(url).use { response ->
            parseMangaList(response)
        }
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.host != baseUrl.toHttpUrl().host || url.pathSegments.size < 2) return null
        return fetchMangaDetails(getHid(url.pathSegments[1]))
    }

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = coroutineScope {
        val hid = getHid(manga.url)
        val detailsDeferred = async { if (fetchDetails) fetchMangaDetails(hid) else manga }
        val chaptersDeferred = async { if (fetchChapters) fetchChapters(manga) else chapters }
        SMangaUpdate(detailsDeferred.await(), chaptersDeferred.await())
    }

    private suspend fun fetchTitle(hid: String): MangaDetailsDto = client.get("$baseUrl/api/v2/titles/$hid").parseAs<MangaDetailsResponse>().data

    private suspend fun fetchMangaDetails(hid: String): SManga = fetchTitle(hid).toSManga()

    private suspend fun fetchChapters(manga: SManga): List<SChapter> {
        val hid = getHid(manga.url)
        val languages = if (allLanguages) fetchTitle(hid).languages else listOf(langCode)

        if (showAsVolumes) {
            val volumes = languages.flatMap { language ->
                fetchAllPages("$baseUrl/api/v2/titles/$hid/volumes", language) { it.parseAs<ApiResponse<VolumeDto>>() }
            }
            if (volumes.isNotEmpty()) {
                return volumes.map { it.toSChapter(manga.url, allLanguages) }.sortedByDescending { it.chapter_number }
            }
        }

        val chapters = languages.flatMap { language ->
            fetchAllPages("$baseUrl/api/v2/titles/$hid/chapters", language) { it.parseAs<ApiResponse<ChapterDto>>() }
        }.map { it.toSChapter(manga.url, allLanguages) }

        return when {
            mergeChapters -> chapters.sortedBy { chapter ->
                val isOfficial = chapter.scanlator == "official"
                if (preferOfficial) !isOfficial else isOfficial
            }.distinctBy { it.memo to it.chapter_number }.sortedByDescending { it.chapter_number }
            allLanguages -> chapters.sortedByDescending { it.chapter_number }
            else -> chapters
        }
    }

    private suspend fun <T> fetchAllPages(endpoint: String, language: String, parse: (Response) -> ApiResponse<T>): List<T> = coroutineScope {
        fun pageUrl(page: Int) = endpoint.toHttpUrl().newBuilder()
            .addQueryParameter("language", language)
            .addQueryParameter("order", "desc")
            .addQueryParameter("page", page.toString())
            .addQueryParameter("limit", "200")
            .addQueryParameter("with_total", "1")
            .build()

        val first = parse(client.get(pageUrl(1)))
        val rest = (2..(first.meta?.lastPage ?: 1)).map { page ->
            async { parse(client.get(pageUrl(page))).data }
        }

        first.data + rest.awaitAll().flatten()
    }

    private fun HttpUrl.Builder.addLanguageFilter() = apply {
        if (!allLanguages) addQueryParameter("languages[]", langCode)
    }

    override val supportRelatedMangasBySearch = true

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val (type, id) = chapter.url.split("/").takeLast(2)
        val endpoint = when (type) {
            "volume" -> "volumes"
            "chapter" -> "chapters"
            else -> error("Refresh manga")
        }

        val data = client.get("$baseUrl/api/v2/$endpoint/$id").parseAs<PagesResponse>()
        return data.data.pages.items.mapIndexed { index, page ->
            Page(index, imageUrl = page.url)
        }
    }

    override val supportsFilterFetching: Boolean get() = true

    override suspend fun fetchFilterData(): JsonElement = client.get("$baseUrl/api/v2/filter-options")
        .parseAs<FilterOptionsResponse>()
        .data
        .toJsonElement()

    override fun getFilterList(data: JsonElement?): FilterList {
        val options = data?.parseAs<FilterOptionsDto>()

        return FilterList(
            buildList<Filter<*>> {
                add(ContentRatingFilter(contentRating))
                add(Filter.Separator())
                add(TypeFilter())
                add(Filter.Separator())
                if (options != null) {
                    add(GenreModeFilter())
                    add(GenreFilter(options.genres))
                    add(Filter.Separator())
                    add(ThemeFilter(options.themes))
                    add(Filter.Separator())
                    add(DemographicFilter(options.demographics))
                    add(Filter.Separator())
                }
                add(StatusFilter())
                add(Filter.Separator())
                add(AuthorFilter())
                add(YearFromFilter())
                add(YearToFilter())
                add(MinChapterFilter())
                add(Filter.Separator())
                add(SortFilter())
            },
        )
    }

    private fun getHid(url: String): String {
        val lastPart = url.removeSuffix("/").substringAfterLast("/")
        return when {
            lastPart.contains(".") -> lastPart.substringAfterLast(".")
            lastPart.contains("-") -> lastPart.substringBefore("-")
            else -> lastPart
        }
    }

    private val contentRating: Set<String>
        get() = preferences.getStringSet(CONTENT_RATING_PREF, emptySet()) ?: emptySet()

    private val showAsVolumes: Boolean
        get() = preferences.getBoolean(PREF_SHOW_AS_VOLUMES, false)

    private val mergeChapters: Boolean
        get() = preferences.getBoolean(PREF_MERGE_CHAPTERS, false)

    private val preferOfficial: Boolean
        get() = preferences.getBoolean(PREF_PREFER_OFFICIAL, true)

    private val solveCaptcha: Boolean
        get() = preferences.getBoolean(PREF_SOLVE_CAPTCHA, false)

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        MultiSelectListPreference(screen.context).apply {
            key = CONTENT_RATING_PREF
            title = "Content Rating (All by default)"
            entries = CONTENT_RATINGS.map { it.replaceFirstChar { c -> c.uppercase() } }.toTypedArray()
            entryValues = CONTENT_RATINGS.toTypedArray()
            summary = contentRating.joinToString { it.replaceFirstChar { c -> c.uppercase() } }
            setDefaultValue(emptySet<String>())
            setOnPreferenceChangeListener { _, values ->
                @Suppress("UNCHECKED_CAST")
                val selected = values as Set<String>
                this.summary = selected.joinToString { it.replaceFirstChar { c -> c.uppercase() } }
                true
            }
        }.let(screen::addPreference)

        SwitchPreferenceCompat(screen.context).apply {
            key = PREF_SHOW_AS_VOLUMES
            title = "Prefer Volume Release"
            summary = SUMMARY_MSG
            setDefaultValue(false)
        }.also(screen::addPreference)

        val mergeChaptersPref = SwitchPreferenceCompat(screen.context).apply {
            key = PREF_MERGE_CHAPTERS
            title = "Merge duplicate chapters"
            summary = SUMMARY_MSG
            setDefaultValue(false)
        }.also { screen.addPreference(it) }

        val preferOfficialPref = SwitchPreferenceCompat(screen.context).apply {
            key = PREF_PREFER_OFFICIAL
            title = "Prefer official chapters"
            setDefaultValue(true)
            setEnabled(mergeChapters)
        }.also { screen.addPreference(it) }

        mergeChaptersPref.setOnPreferenceChangeListener { _, newValue ->
            preferOfficialPref.setEnabled(newValue as Boolean)
            true
        }

        SwitchPreferenceCompat(screen.context).apply {
            key = PREF_SOLVE_CAPTCHA
            title = "Automatically solve shape-selecting captcha"
            setDefaultValue(false)
        }.also(screen::addPreference)
    }

    companion object {
        private const val CONTENT_RATING_PREF = "pref_content_rating"
        private const val PREF_SHOW_AS_VOLUMES = "show_as_volumes"
        private const val PREF_MERGE_CHAPTERS = "merge_chapters"
        private const val PREF_PREFER_OFFICIAL = "prefer_official"
        private const val PREF_SOLVE_CAPTCHA = "solve_captcha"
        private const val SUMMARY_MSG = "Requires Chapter List Refresh to Apply"
    }
}

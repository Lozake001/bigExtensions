package keiyoushi.source

import android.util.Log
import com.squareup.zstd.okio.zstdCompress
import com.squareup.zstd.okio.zstdDecompress
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import keiyoushi.network.CacheControlInterceptor
import keiyoushi.network.RateLimitInterceptor
import keiyoushi.utils.applicationContext
import keiyoushi.utils.firstInstanceOrNull
import keiyoushi.utils.jsonInstance
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import kotlinx.serialization.json.okio.encodeToBufferedSink
import okhttp3.CompressionInterceptor
import okhttp3.Gzip
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.brotli.Brotli
import okhttp3.brotli.BrotliInterceptor
import okhttp3.zstd.Zstd
import okio.buffer
import okio.sink
import okio.source
import rx.Observable
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.days

abstract class KeiSource : HttpSource() {

    init {
        val delegate = object : Lazy<Headers> {
            override val value: Headers get() = headersBuilder().build()
            override fun isInitialized(): Boolean = true
        }

        HttpSource::class.java.getDeclaredField($$"headers$delegate").apply {
            isAccessible = true
            set(this@KeiSource, delegate)
        }
    }

    protected open fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = this

    final override val client: OkHttpClient by lazy {
        network.client.newBuilder().apply {
            with(interceptors()) {
                check(
                    this.any { it.javaClass.simpleName == "UncaughtExceptionInterceptor" },
                ) {
                    "UncaughtExceptionInterceptor must be present in default client"
                }

                check(
                    this.any { it.javaClass.simpleName == "UserAgentInterceptor" },
                ) {
                    "UserAgentInterceptor must be present in default client"
                }

                check(
                    this.any { it.javaClass.simpleName == "CloudflareInterceptor" },
                ) {
                    "CloudflareInterceptor must be present in default client"
                }
            }

            with(networkInterceptors()) {
                check(
                    this.none { it.javaClass.simpleName == "IgnoreGzipInterceptor" },
                ) {
                    "IgnoreGzipInterceptor must not be present in default client"
                }

                check(
                    this.none { it is BrotliInterceptor },
                ) {
                    "BrotliInterceptor must not be present in default client"
                }
            }

            configureClient()

            interceptors().apply {
                val cloudflareInterceptor = firstOrNull { it.javaClass.simpleName == "CloudflareInterceptor" }
                if (cloudflareInterceptor != null) {
                    remove(cloudflareInterceptor)
                    add(cloudflareInterceptor)
                }
            }

            addInterceptor(CompressionInterceptor(Brotli, Gzip, Zstd))

            addNetworkInterceptor(CacheControlInterceptor())

            networkInterceptors().apply {
                val rateLimiter = firstInstanceOrNull<RateLimitInterceptor>()
                if (rateLimiter != null) {
                    remove(rateLimiter)
                    add(rateLimiter)
                }
            }
        }.build()
    }

    protected open fun Headers.Builder.configureHeaders(): Headers.Builder = this

    final override fun headersBuilder() = super.headersBuilder()
        .set("Referer", "$baseUrl/")
        .set("Origin", baseUrl)
        .configureHeaders()

    abstract override suspend fun getPopularManga(page: Int): MangasPage

    override val supportsLatest get() = true

    abstract override suspend fun getLatestUpdates(page: Int): MangasPage

    abstract suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage

    protected open suspend fun getMangaByUrl(url: HttpUrl): SManga? = throw Exception("getMangaByUrl not implemented")

    protected open suspend fun getMangasByUrl(url: HttpUrl, page: Int): MangasPage {
        val manga = getMangaByUrl(url)

        return MangasPage(listOfNotNull(manga), hasNextPage = false)
    }

    final override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
        query.toHttpUrlOrNull()?.also { url ->
            return getMangasByUrl(url, page)
        }

        return getSearchMangaList(page, query, filters)
    }

    private val filterFetchInFlight = AtomicBoolean(false)
    private val filterFetchAttemptCount = AtomicInteger(0)
    private val maxFilterFetchAttempts = 3
    private val filterCacheDir: File by lazy {
        applicationContext.cacheDir.resolve("source_$id").apply { mkdirs() }
    }
    private val filterCacheFile: File by lazy {
        filterCacheDir.resolve("filters.json.zst")
    }

    protected open val supportsFilterFetching: Boolean get() = false

    protected open val filterFetchHint: String get() = "Tap 'Reset' to load filters"

    protected open suspend fun fetchFilterData(): JsonElement = JsonNull

    protected open fun getFilterList(data: JsonElement?): FilterList = FilterList()

    final override fun getFilterList(): FilterList {
        if (!supportsFilterFetching) return getFilterList(data = null)

        val (cached, isFresh) = readFilterCacheState()
        val parsed = cached?.let {
            try {
                getFilterList(it)
            } catch (e: Exception) {
                Log.e(name, "Failed to parse filter data", e)
                null
            }
        }

        if (parsed == null || !isFresh) {
            triggerBackgroundFilterFetch()
        }

        if (parsed != null) return parsed

        return FilterList(
            buildList {
                addAll(getFilterList(data = null))
                if (isNotEmpty()) {
                    add(Filter.Separator())
                }
                add(Filter.Header(filterFetchHint))
            },
        )
    }

    private data class FilterCacheState(val data: JsonElement?, val isFresh: Boolean)

    private fun readFilterCacheState(): FilterCacheState {
        val file = filterCacheFile
        if (!file.exists()) return FilterCacheState(data = null, isFresh = false)

        val age = System.currentTimeMillis() - file.lastModified()
        val isFresh = age <= 3.days.inWholeMilliseconds

        val data = try {
            file.source().zstdDecompress().buffer().use { source ->
                jsonInstance.decodeFromBufferedSource(JsonElement.serializer(), source)
            }
        } catch (_: Exception) {
            null
        }

        return FilterCacheState(data, isFresh)
    }

    private fun writeFilterCache(data: JsonElement) {
        filterCacheDir.mkdirs()
        val tmpFile = File.createTempFile("filters", ".tmp", filterCacheDir)

        try {
            tmpFile.sink().zstdCompress().buffer().use { sink ->
                jsonInstance.encodeToBufferedSink(JsonElement.serializer(), data, sink)
            }

            if (!tmpFile.renameTo(filterCacheFile)) {
                filterCacheFile.delete()
                if (!tmpFile.renameTo(filterCacheFile)) {
                    throw IOException("Failed to move $tmpFile to $filterCacheFile")
                }
            }
        } finally {
            tmpFile.delete()
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun triggerBackgroundFilterFetch() {
        if (filterFetchAttemptCount.get() >= maxFilterFetchAttempts) return
        if (!filterFetchInFlight.compareAndSet(false, true)) return

        GlobalScope.launch(Dispatchers.IO) {
            try {
                val data = fetchFilterData()
                writeFilterCache(data)
                filterFetchAttemptCount.set(0)
            } catch (e: Exception) {
                Log.e(name, "Failed to fetch filter data", e)
                filterFetchAttemptCount.incrementAndGet()
            } finally {
                filterFetchInFlight.set(false)
            }
        }
    }

    abstract suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate

    private val updatesInFlight = ConcurrentHashMap<String, Boolean>()

    final override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        check(fetchDetails || fetchChapters) { "getMangaUpdate called with nothing to fetch (fetchDetails=false, fetchChapters=false)" }

        check(updatesInFlight.putIfAbsent(manga.url, true) == null) { "getMangaUpdate must not be called concurrently for same manga" }

        try {
            val update = fetchMangaUpdate(manga, chapters, fetchDetails, fetchChapters)

            return SMangaUpdate(
                manga = update.manga.apply { initialized = true },
                chapters = update.chapters,
            )
        } finally {
            updatesInFlight.remove(manga.url)
        }
    }

    override val supportsRelatedMangas get() = false

    protected open val supportRelatedMangasBySearch get() = false

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override val disableRelatedMangasBySearch get() = !supportRelatedMangasBySearch

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override val disableRelatedMangas get() = false

    override suspend fun fetchRelatedMangaList(manga: SManga): List<SManga> = emptyList()

    override fun getMangaUrl(manga: SManga): String = baseUrl + manga.url

    override fun getChapterUrl(chapter: SChapter): String = baseUrl + chapter.url

    abstract override suspend fun getPageList(chapter: SChapter): List<Page>

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    @Suppress("DEPRECATION")
    final override fun fetchPopularManga(page: Int): Observable<MangasPage> = super.fetchPopularManga(page)

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun popularMangaRequest(page: Int) = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun popularMangaParse(response: Response) = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    @Suppress("DEPRECATION")
    final override fun fetchLatestUpdates(page: Int): Observable<MangasPage> = super.fetchLatestUpdates(page)

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun latestUpdatesRequest(page: Int) = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun latestUpdatesParse(response: Response) = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    @Suppress("DEPRECATION")
    final override fun fetchSearchManga(page: Int, query: String, filters: FilterList): Observable<MangasPage> = super.fetchSearchManga(page, query, filters)

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun searchMangaRequest(page: Int, query: String, filters: FilterList) = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun searchMangaParse(response: Response) = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    @Suppress("DEPRECATION")
    final override fun fetchMangaDetails(manga: SManga): Observable<SManga> = super.fetchMangaDetails(manga)

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun mangaDetailsRequest(manga: SManga) = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun mangaDetailsParse(response: Response) = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun relatedMangaListRequest(manga: SManga) = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun relatedMangaListParse(response: Response): List<SManga> = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    @Suppress("DEPRECATION")
    final override fun fetchChapterList(manga: SManga): Observable<List<SChapter>> = super.fetchChapterList(manga)

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun chapterListRequest(manga: SManga) = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun chapterListParse(response: Response) = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    @Suppress("DEPRECATION")
    final override fun prepareNewChapter(chapter: SChapter, manga: SManga) = super.prepareNewChapter(chapter, manga)

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    @Suppress("DEPRECATION")
    final override fun fetchPageList(chapter: SChapter): Observable<List<Page>> = super.fetchPageList(chapter)

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun pageListRequest(chapter: SChapter) = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun pageListParse(response: Response) = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    @Suppress("DEPRECATION")
    final override fun fetchImageUrl(page: Page): Observable<String> = super.fetchImageUrl(page)

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun imageUrlRequest(page: Page) = throw UnsupportedOperationException()

    @Deprecated("Hidden", level = DeprecationLevel.HIDDEN)
    final override fun imageUrlParse(response: Response) = throw UnsupportedOperationException()
}

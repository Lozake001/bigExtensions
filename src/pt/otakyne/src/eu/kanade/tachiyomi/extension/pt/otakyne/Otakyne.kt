package eu.kanade.tachiyomi.extension.pt.otakyne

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
import kotlinx.serialization.json.JsonElement
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException

@Source
abstract class Otakyne : KeiSource() {

    private val apiUrl get() = "$baseUrl$API_PATH"

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(3) { it.encodedPath.startsWith(API_PATH) }

    override suspend fun getPopularManga(page: Int): MangasPage = getMangaList("hot", page)

    override suspend fun getLatestUpdates(page: Int): MangasPage = getMangaList("latest", page)

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val search = query.trim()
        if (search.isNotEmpty()) {
            return getMangaList("search", page) { addQueryParameter("q", search) }
        }

        return getMangaList("explore", page) { filters.filterIsInstance<UrlFilter>().forEach { it.addToUrl(this) } }
    }

    private suspend fun getMangaList(path: String, page: Int, parameters: HttpUrl.Builder.() -> Unit = {}): MangasPage {
        val url = "$apiUrl/$CATALOG_LANG/$path".toHttpUrl().newBuilder()
            .apply(parameters)
            .addQueryParameter("page", page.toString())
            .build()
        val result = client.get(url).parseAs<BookListDto>()

        return MangasPage(result.toSMangas(baseUrl), result.hasMore)
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        val segments = url.pathSegments
        if (segments.getOrNull(0) !in MANGA_PATH_SEGMENTS || segments.getOrNull(1) != CATALOG_LANG) return null
        val id = segments.getOrNull(2)?.takeIf(String::isNotEmpty) ?: return null

        return getBook("/manga/$CATALOG_LANG/$id").toSManga(baseUrl)
    }

    override suspend fun fetchMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val details = if (fetchDetails) getBook(manga.url).toSManga(baseUrl) else manga
        val chapterList = if (fetchChapters) {
            client.get("${bookApiUrl(manga.url)}/chapters").parseAs<List<ChapterDto>>().toSChapters(manga.url)
        } else {
            chapters
        }

        return SMangaUpdate(manga = details, chapters = chapterList)
    }

    private suspend fun getBook(mangaUrl: String): BookDto = client.get(bookApiUrl(mangaUrl)).parseAs<BookDto>()

    private fun bookApiUrl(mangaUrl: String): String {
        val segments = (baseUrl + mangaUrl).toHttpUrl().pathSegments

        return "$apiUrl/${segments[1]}/books/${segments[2]}"
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val segments = (baseUrl + chapter.url).toHttpUrl().pathSegments
        val url = "$apiUrl/me/chapters/${segments[1]}/${segments.last()}"
        val response = client.get(url, cacheControl = CacheControl.FORCE_NETWORK, ensureSuccess = false)
        if (!response.isSuccessful) throw IOException(response.errorMessage())
        val images = response.parseAs<ChapterPagesDto>().imageUrls(baseUrl)
        if (images.isEmpty()) throw IOException(UNAVAILABLE_MESSAGE)

        return images.mapIndexed { index, image -> Page(index, imageUrl = image) }
    }

    private fun Response.errorMessage(): String {
        val status = code
        val error = runCatching { parseAs<ErrorResponseDto>().error }.getOrNull()

        return when {
            status == 401 -> LOGIN_MESSAGE
            error?.code == "READING_LIMIT" -> LIMIT_MESSAGE
            error?.code == "CHAPTER_UNAVAILABLE" -> UNAVAILABLE_MESSAGE
            else -> error?.message?.takeIf(String::isNotBlank) ?: "A Otakyne respondeu $status."
        }
    }

    override val supportsFilterFetching: Boolean get() = true

    override suspend fun fetchFilterData(): JsonElement {
        val categories = client.get("$apiUrl/$CATALOG_LANG/categories").parseAs<List<CategoryDto>>()
        val years = client.get("$apiUrl/$CATALOG_LANG/years").parseAs<List<String>>()

        return FilterDataDto(categories.sortedBy(CategoryDto::name), years).toJsonElement()
    }

    override fun getFilterList(data: JsonElement?): FilterList {
        val filterData = data?.parseAs<FilterDataDto>()

        return FilterList(
            listOfNotNull(
                Filter.Header("Os filtros são ignorados na busca por texto"),
                SortFilter(),
                StatusFilter(),
                filterData?.categories?.takeIf(List<CategoryDto>::isNotEmpty)?.let(::GenreFilter),
                filterData?.years?.takeIf(List<String>::isNotEmpty)?.let(::YearFilter),
                LetterFilter(),
            ),
        )
    }

    companion object {
        private const val API_PATH = "/api"
        private const val CATALOG_LANG = "br"
        private val MANGA_PATH_SEGMENTS = listOf("manga", "ler")
        private const val LOGIN_MESSAGE =
            "A Otakyne exige conta para ler. Abra a fonte na WebView, faça login com o e-mail confirmado e tente de novo."
        private const val LIMIT_MESSAGE =
            "O tempo de leitura grátis da sua conta na Otakyne terminou. O site exige a assinatura Otakyne Plus para continuar."
        private const val UNAVAILABLE_MESSAGE = "Este capítulo está indisponível na Otakyne no momento."
    }
}

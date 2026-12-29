package eu.kanade.tachiyomi.extension.pt.mangotoons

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
import keiyoushi.utils.getLocalStorage
import keiyoushi.utils.parseAs
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException

@Source
abstract class MangoToons : KeiSource() {

    private val apiUrl = "https://api.mangotoons.com/api/v1"

    private val tokenMutex = Mutex()

    private var token: String? = null

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(3) { it.encodedPath.startsWith("/api/") }

    override fun Headers.Builder.configureHeaders(): Headers.Builder = this
        .add("Accept", "application/json")

    override suspend fun getPopularManga(page: Int): MangasPage = getMangaList(page, sort = "populares")

    override suspend fun getLatestUpdates(page: Int): MangasPage = getMangaList(page, sort = "recentes")

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage = getMangaList(
        page = page,
        sort = filters.firstInstanceOrNull<SortFilter>()?.selectedValue ?: "populares",
        query = query,
        format = filters.firstInstanceOrNull<FormatFilter>()?.selectedValue,
        status = filters.firstInstanceOrNull<StatusFilter>()?.selectedValue,
    )

    private suspend fun getMangaList(
        page: Int,
        sort: String,
        query: String? = null,
        format: String? = null,
        status: String? = null,
    ): MangasPage {
        val url = "$apiUrl/obras".toHttpUrl().newBuilder()
            .addQueryParameter("pagina", page.toString())
            .addQueryParameter("ordenar", sort)
            .apply {
                query?.takeIf(String::isNotBlank)?.let { addQueryParameter("busca", it) }
                format?.takeIf(String::isNotBlank)?.let { addQueryParameter("formato", it) }
                status?.takeIf(String::isNotBlank)?.let { addQueryParameter("status", it) }
            }
            .build()

        val result = authorizedGet(url).parseAs<ListDto>()

        return MangasPage(result.mangas, result.hasNextPage)
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.pathSegments.firstOrNull() != "obra") return null
        val id = url.pathSegments.getOrNull(1)?.takeIf { it.all(Char::isDigit) } ?: return null
        val manga = SManga.create().apply { this.url = id }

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
        val work = authorizedGet("$apiUrl/obras/${manga.workId}".toHttpUrl()).parseAs<WorkDto>()

        return SMangaUpdate(manga = work.toSManga(), chapters = work.chapterList)
    }

    private val SManga.workId get() = url.substringAfterLast('/')

    override fun getMangaUrl(manga: SManga): String = "$baseUrl/obra/${manga.workId}"

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val segments = chapter.url.split('/')
        val url = "$apiUrl/leitor/obras".toHttpUrl().newBuilder()
            .addPathSegment(segments[2])
            .addPathSegment("capitulos")
            .addPathSegment(segments[4])
            .addPathSegment("manifest")
            .build()

        val manifest = authorizedGet(url, notFoundMessage = "Capítulo não encontrado. Atualize a lista de capítulos da obra.").parseAs<ManifestDto>()
        val pages = manifest.toPageList()

        if (pages.isEmpty() && manifest.isVip) {
            throw IOException("Capítulo bloqueado por paywall na MangoToons.")
        }

        return pages
    }

    override fun getFilterList(data: JsonElement?): FilterList = FilterList(
        SortFilter(),
        FormatFilter(),
        StatusFilter(),
    )

    private suspend fun authorizedGet(url: HttpUrl, notFoundMessage: String? = null): Response {
        val used = token
        var response = client.get(url, authHeaders(used), ensureSuccess = false)
        if (response.code == 401) {
            response.close()
            response = client.get(url, authHeaders(refreshToken(used)), ensureSuccess = false)
        }
        if (response.isSuccessful) return response

        val code = response.code
        response.close()
        throw IOException(
            when {
                code == 401 -> LOGIN_MESSAGE
                code == 404 && notFoundMessage != null -> notFoundMessage
                else -> "HTTP error $code"
            },
        )
    }

    private suspend fun refreshToken(used: String?): String? = tokenMutex.withLock {
        if (token == used) token = getLocalStorage(baseUrl, TOKEN_KEY)?.takeIf(String::isNotBlank)
        token
    }

    private fun authHeaders(token: String?): Headers = headers.newBuilder()
        .apply { token?.let { set("Authorization", "Bearer $it") } }
        .build()

    companion object {
        private const val TOKEN_KEY = "mangotoons_jwt_token"
        private const val LOGIN_MESSAGE = "A MangoToons agora exige conta, que é gratuita. Abra a fonte na WebView, faça login e tente de novo."
    }
}

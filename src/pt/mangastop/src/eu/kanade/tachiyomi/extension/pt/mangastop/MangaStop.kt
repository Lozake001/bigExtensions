package eu.kanade.tachiyomi.extension.pt.mangastop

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
import keiyoushi.utils.runWebView
import keiyoushi.utils.toJsonRequestBody
import keiyoushi.utils.toJsonString
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.time.Duration.Companion.seconds

@Source
abstract class MangaStop : KeiSource() {

    private val apiUrl get() = "$baseUrl/wp-json/mangastop/v1"

    private val antiScrapeLock = Any()

    @Volatile
    private var antiScrapeKey: String? = null

    private val antiScrapeClient by lazy { network.client.newBuilder().build() }

    override fun OkHttpClient.Builder.configureClient(): OkHttpClient.Builder = rateLimit(1) { it.encodedPath.startsWith("/wp-json/") }
        .addInterceptor { chain -> interceptApi(chain) }

    override fun Headers.Builder.configureHeaders(): Headers.Builder = this
        .add("Accept", "application/json")

    private fun interceptApi(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.encodedPath.startsWith("/wp-json/")) return chain.proceed(request)

        var rejectedKey: String? = null
        val keySources = listOf(
            { solveAntiScrape() },
            { BrowserHandshake(baseUrl, request.header("User-Agent")).awaitKey { chain.call().isCanceled() } },
        )
        antiScrapeKey?.let { key ->
            val response = chain.proceed(signRequest(request, key))
            if (response.code != 403) return response
            response.close()
            rejectedKey = key
        }
        for (keySource in keySources) {
            val key = renewKey(rejectedKey, keySource) ?: continue
            val response = chain.proceed(signRequest(request, key))
            if (response.code != 403) return response
            response.close()
            rejectedKey = key
        }
        throw IOException(VERIFICATION_MESSAGE)
    }

    private fun renewKey(rejectedKey: String?, keySource: () -> String?): String? = synchronized(antiScrapeLock) {
        antiScrapeKey?.takeIf { it != rejectedKey } ?: keySource().also { antiScrapeKey = it }
    }

    private fun signRequest(request: Request, key: String): Request {
        val timestamp = (System.currentTimeMillis() / 1000L).toString()
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key.toByteArray(), "HmacSHA256")) }
        val signature = mac.doFinal(timestamp.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
        return request.newBuilder().header("X-Request-Token", "$timestamp.$signature").build()
    }

    private fun solveAntiScrape(): String? {
        val challenge = antiScrapeClient.newCall(Request.Builder().url("$apiUrl/anti-scrape/challenge").build())
            .execute()
            .parseUnlessRefused<AntiScrapeChallengeDto>()
            ?.takeIf { it.id.isNotEmpty() && it.code.isNotEmpty() }
            ?: return null

        val answer: JsonElement = runCatching { JsonPrimitive(AntiScrape.evaluate(challenge.code)) }
            .recoverCatching { runBlocking { evaluateChallengeCode(challenge.code) } }
            .getOrNull()
            ?: return null

        val body = AntiScrapeSolveRequest(challenge.id, answer).toJsonRequestBody()
        return antiScrapeClient.newCall(Request.Builder().url("$apiUrl/anti-scrape/solve").post(body).build())
            .execute()
            .parseUnlessRefused<AntiScrapeSolveDto>()
            ?.sk
    }

    private inline fun <reified T> Response.parseUnlessRefused(): T? = use {
        if (code >= 500) throw IOException("O MangásTop está fora do ar (HTTP $code). Tente de novo daqui a pouco.")
        if (!isSuccessful) return null
        try {
            parseAs<T>()
        } catch (_: SerializationException) {
            null
        }
    }

    private suspend fun evaluateChallengeCode(code: String): JsonElement {
        val raw = runWebView(timeout = 20.seconds) {
            blockImages = true
            onPageFinished {
                val script = "(function(){try{var v=Function('return ' + ${code.toJsonString()})();return JSON.stringify(v);}catch(e){return 'null';}})()"
                evaluateJs(script) { value -> resolve(value) }
            }
            loadData(baseUrl, "<html><body></body></html>")
        }
        val json = raw.parseAs<String>()
        return Json.parseToJsonElement(json).takeUnless { it is JsonNull } ?: throw IOException(VERIFICATION_MESSAGE)
    }

    override suspend fun getPopularManga(page: Int): MangasPage = paginated("$apiUrl/mais-populares", page)

    override suspend fun getLatestUpdates(page: Int): MangasPage = paginated("$apiUrl/recentes", page)

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        if (query.isNotBlank()) {
            val url = "$apiUrl/busca".toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("pagina", page.toString())
                .build()
            val result = client.get(url).parseAs<SearchDto>()

            return MangasPage(result.mangas, result.hasNextPage)
        }

        val genre = filters.firstInstanceOrNull<GenreFilter>()?.selectedValue
        if (!genre.isNullOrBlank()) {
            val url = "$apiUrl/genero".toHttpUrl().newBuilder()
                .addQueryParameter("slug", genre)
                .addQueryParameter("pagina", page.toString())
                .addQueryParameter("por_pagina", PAGE_SIZE.toString())
                .build()

            return client.get(url).parseAs<ListDto>().toMangasPage()
        }

        return paginated(
            "$apiUrl/manga",
            page,
            type = filters.firstInstanceOrNull<TypeFilter>()?.selectedValue,
        )
    }

    private suspend fun paginated(endpoint: String, page: Int, type: String? = null): MangasPage {
        val url = endpoint.toHttpUrl().newBuilder()
            .addQueryParameter("pagina", page.toString())
            .addQueryParameter("por_pagina", PAGE_SIZE.toString())
            .apply { type?.takeIf(String::isNotBlank)?.let { addQueryParameter("tipo", it) } }
            .build()

        return client.get(url).parseAs<ListDto>().toMangasPage()
    }

    private fun ListDto.toMangasPage() = MangasPage(mangas, hasNextPage)

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        if (url.pathSegments.firstOrNull() != "obra") return null
        val id = url.pathSegments.getOrNull(1)?.takeIf { it.all(Char::isDigit) } ?: return null
        val manga = SManga.create().apply { this.url = "/obra/$id" }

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
        val details = client.get("$apiUrl/obra/${manga.url.substringAfterLast('/')}").parseAs<MangaDto>()

        return SMangaUpdate(manga = details.toSManga(), chapters = details.chapterList)
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> = client.get("$apiUrl/leitor/${chapter.url}").parseAs<PagesDto>().toPageList()

    override fun getFilterList(data: JsonElement?) = FilterList(TypeFilter(), GenreFilter())

    override fun getMangaUrl(manga: SManga): String = baseUrl + manga.url

    override fun getChapterUrl(chapter: SChapter): String = "$baseUrl/leitor/${chapter.url}"

    companion object {
        private const val PAGE_SIZE = 28
        private const val VERIFICATION_MESSAGE =
            "O MangásTop recusou a consulta mesmo depois da verificação anti-robô. Espere um pouco e tente de novo."
    }
}

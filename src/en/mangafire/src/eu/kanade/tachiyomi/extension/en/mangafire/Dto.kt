package eu.kanade.tachiyomi.extension.en.mangafire

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jsoup.Jsoup
import kotlin.math.floor

@Serializable
class ApiResponse<T>(
    val data: List<T>,
    val meta: ApiMeta? = null,
)

@Serializable
class ApiMeta(
    @SerialName("last_page") val lastPage: Int = 1,
    @SerialName("has_more") val hasMore: Boolean = false,
)

@Serializable
class FilterOptionsResponse(val data: FilterOptionsDto)

@Serializable
class FilterOptionsDto(
    val genres: List<FilterOptionDto> = emptyList(),
    val themes: List<FilterOptionDto> = emptyList(),
    val demographics: List<FilterOptionDto> = emptyList(),
)

@Serializable
class FilterOptionDto(val id: Int, val name: String)

@Serializable
class TagResponse(val data: List<TagDto> = emptyList())

@Serializable
class TagDto(val id: Int, val type: String)

@Serializable
class MangaDto(
    private val url: String,
    private val title: String,
    private val poster: PosterDto? = null,
) {
    fun toSManga() = SManga.create().apply {
        url = this@MangaDto.url
        title = this@MangaDto.title
        thumbnail_url = poster?.large
    }
}

@Serializable
class MangaDetailsResponse(val data: MangaDetailsDto)

@Serializable
class MangaDetailsDto(
    private val url: String,
    private val title: String,
    private val type: String? = null,
    private val status: String? = null,
    private val poster: PosterDto? = null,
    @SerialName("synopsis_html") private val synopsisHtml: String? = null,
    private val authors: List<EntityDto>? = null,
    private val artists: List<EntityDto>? = null,
    private val genres: List<EntityDto>? = null,
    private val themes: List<EntityDto>? = null,
    private val demographics: List<EntityDto>? = null,
    val languages: List<String> = emptyList(),
) {
    fun toSManga() = SManga.create().apply {
        url = this@MangaDetailsDto.url
        title = this@MangaDetailsDto.title
        thumbnail_url = poster?.large
        author = authors?.joinToString { it.name }
        artist = artists?.joinToString { it.name }
        description = synopsisHtml?.let { Jsoup.parseBodyFragment(it).text() }
        genre = buildList {
            type?.replaceFirstChar { it.uppercase() }?.let { add(it) }
            genres?.forEach { add(it.name) }
            demographics?.forEach { add(it.name) }
            themes?.forEach { add(it.name) }
        }.joinToString()
        status = when (this@MangaDetailsDto.status?.lowercase()) {
            "releasing" -> SManga.ONGOING
            "finished" -> SManga.COMPLETED
            "on_hiatus" -> SManga.ON_HIATUS
            "discontinued" -> SManga.CANCELLED
            else -> SManga.UNKNOWN
        }
        initialized = true
    }
}

@Serializable
class PosterDto(val large: String? = null)

@Serializable
class EntityDto(val name: String)

@Serializable
class VolumeDto(
    private val id: String,
    private val number: Float,
    private val name: String? = null,
    @SerialName("chapter_count") private val chapterCount: Int,
    private val language: String,
) {
    fun toSChapter(mangaUrl: String, tagLanguage: Boolean): SChapter = SChapter.create().apply {
        url = "$mangaUrl/volume/$id"
        if (tagLanguage) {
            memo = buildJsonObject { put("mihon.lang", language.toMihonLanguage()) }
        }
        chapter_number = number
        name = buildString {
            append("Vol. ${number.toString().removeSuffix(".0")}")
            if (!this@VolumeDto.name.isNullOrBlank()) {
                append(" - ")
                append(this@VolumeDto.name)
            }
        }
        scanlator = "$chapterCount chapters"
    }
}

@Serializable
class ChapterDto(
    private val id: String,
    private val number: Float,
    private val name: String? = null,
    @SerialName("created_at") private val createdAt: Long? = null,
    private val type: String? = null,
    private val language: String,
) {
    fun toSChapter(mangaUrl: String, tagLanguage: Boolean): SChapter = SChapter.create().apply {
        url = "$mangaUrl/chapter/$id"
        if (tagLanguage) {
            memo = buildJsonObject { put("mihon.lang", language.toMihonLanguage()) }
        }
        when {
            this@ChapterDto.name.isNullOrBlank() -> number to "Ch. ${number.toString().removeSuffix(".0")}"

            else -> when (val extractedNumber = chapterRegex.find(this@ChapterDto.name)?.value?.toFloatOrNull()) {
                null -> number to "Ch. ${number.toString().removeSuffix(".0")} - ${this@ChapterDto.name}"
                floor(number) -> number to this@ChapterDto.name
                else -> extractedNumber to this@ChapterDto.name
            }
        }.let { (a, b) ->
            chapter_number = a
            name = b
        }
        scanlator = type ?: "Unknown"
        date_upload = createdAt?.times(1000L) ?: 0L
    }

    companion object {
        private val chapterRegex = """(?<=\b(?:ch(?:\.|apter)?|ep(?:\.|isode)?)\s?)\d+(?:\.\d+)?""".toRegex(RegexOption.IGNORE_CASE)
    }
}

@Serializable
class PagesResponse(val data: ChapterDataDto)

@Serializable
class ChapterDataDto(val pages: PageListDto)

@Serializable
class PageListDto(val items: List<PageDto>)

@Serializable
class PageDto(val url: String)

private fun String.toMihonLanguage() = when (val code = lowercase()) {
    "pt-br" -> "pt-BR"
    "es-la" -> "es-419"
    else -> code
}

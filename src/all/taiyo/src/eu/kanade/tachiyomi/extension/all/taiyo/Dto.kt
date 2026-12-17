package eu.kanade.tachiyomi.extension.all.taiyo

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import keiyoushi.utils.tryParse
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Instant

private val LOWERCASE_WORDS = setOf("of", "the", "and", "in", "on", "to", "a", "an", "as", "by", "for", "from", "with")

private val KNOWN_TAG_LABELS = (GENRES + FORMATS).associate { (label, key) -> key to label } + mapOf(
    "CGI" to "CGI",
    "FULL_CGI" to "Full CGI",
    "DILF" to "DILF",
    "MILF" to "MILF",
    "LGBTQ_THEMES" to "LGBTQ+ Themes",
    "POV" to "POV",
    "VTUBER" to "VTuber",
    "ESPORTS" to "Esports",
    "AI" to "AI",
)

private fun String.formatLabel(): String = KNOWN_TAG_LABELS[this]
    ?: lowercase()
        .split('_')
        .mapIndexed { index, word ->
            if (index > 0 && word in LOWERCASE_WORDS) word else word.replaceFirstChar(Char::uppercase)
        }
        .joinToString(" ")

private fun String.toMihonLanguage(): String = when (val code = lowercase()) {
    "pt_br" -> "pt-BR"
    "pt_pt" -> "pt"
    "es_la" -> "es-419"
    "zh" -> "zh-Hans"
    "zh_hk" -> "zh-Hant"
    else -> code
}

private fun Map<String, String>.localized(apiLang: String): String? {
    val order = if (apiLang == "pt_br") listOf("pt_br", "en", "pt_pt") else listOf("en", "pt_br", "pt_pt")

    return order.firstNotNullOfOrNull { this[it]?.trim()?.takeIf(String::isNotEmpty) }
        ?: values.firstNotNullOfOrNull { it.trim().takeIf(String::isNotEmpty) }
}

@Serializable
class SearchRequestDto(
    val q: String,
    val filter: SearchFilterDto? = null,
    val sort: List<SortDto>? = null,
    val page: Int,
    val perPage: Int,
)

@Serializable
class SearchFilterDto(
    val type: StringFilterDto? = null,
    val status: StringFilterDto? = null,
    val contentRating: StringFilterDto? = null,
    val demography: StringFilterDto? = null,
    val countryOfOrigin: StringFilterDto? = null,
    val chapterLanguages: ArrayFilterDto? = null,
    val tags: ArrayFilterDto? = null,
    val startDate: DateFilterDto? = null,
    val chapterCount: IntFilterDto? = null,
)

@Serializable
class StringFilterDto(
    @SerialName("in")
    val values: List<String>,
)

@Serializable
class ArrayFilterDto(
    val hasAll: List<String>? = null,
    val hasAny: List<String>? = null,
    val hasNone: List<String>? = null,
)

@Serializable
class DateFilterDto(
    val between: List<String>,
)

@Serializable
class IntFilterDto(
    val gte: Int,
)

@Serializable
class SortDto(
    val field: String,
    val direction: String,
)

@Serializable
class EnvelopeDto<T>(
    val data: T,
)

@Serializable
class PagedEnvelopeDto<T>(
    val data: List<T>,
    val meta: PageMetaDto,
)

@Serializable
class PageMetaDto(
    val page: Int,
    val perPage: Int,
    val total: Int,
) {
    fun hasNextPage(maxResults: Int = Int.MAX_VALUE): Boolean = page * perPage < minOf(total, maxResults)
}

@Serializable
class SearchTitleDto(
    val title: String,
)

@Serializable
class SearchMediaDto(
    private val id: String,
    private val mainTitle: SearchTitleDto? = null,
    private val titles: List<String> = emptyList(),
    private val coverUrl: String? = null,
) {
    fun toSManga(): SManga? {
        val resolvedTitle = mainTitle?.title?.trim()?.takeIf(String::isNotEmpty)
            ?: titles.firstNotNullOfOrNull { it.trim().takeIf(String::isNotEmpty) }
            ?: return null

        return SManga.create().apply {
            url = id
            title = resolvedTitle
            thumbnail_url = coverUrl
        }
    }
}

@Serializable
class LatestMediaDto(
    private val id: String,
    private val title: String? = null,
    private val coverUrl: String? = null,
    val chapters: List<LatestChapterDto> = emptyList(),
) {
    fun toSManga(): SManga? {
        val resolvedTitle = title?.trim()?.takeIf(String::isNotEmpty) ?: return null

        return SManga.create().apply {
            url = id
            title = resolvedTitle
            thumbnail_url = coverUrl
        }
    }
}

@Serializable
class LatestChapterDto(
    val language: String,
    val isExternal: Boolean = false,
)

@Serializable
class MediaDetailsDto(
    private val id: String,
    private val startDate: String? = null,
    private val synopsis: Map<String, String> = emptyMap(),
    private val contentRating: String,
    private val type: String,
    private val status: String,
    private val demography: String,
    private val tags: List<MediaTagDto>? = null,
    private val titles: List<MediaTitleDto> = emptyList(),
    private val covers: List<MediaCoverDto> = emptyList(),
    private val staffs: List<MediaStaffDto> = emptyList(),
) {
    private fun staffByRole(role: String): String? = staffs
        .filter { it.role == role }
        .map { it.name.trim() }
        .filter(String::isNotEmpty)
        .distinct()
        .takeIf(List<String>::isNotEmpty)
        ?.joinToString()

    fun toSManga(apiLang: String): SManga {
        val mainTitle = titles.firstOrNull { it.isMainTitle }?.title?.trim()?.takeIf(String::isNotEmpty)
            ?: titles
                .sortedWith(compareBy<MediaTitleDto>({ it.isAcronym }, { it.priority }))
                .firstNotNullOfOrNull { it.title.trim().takeIf(String::isNotEmpty) }
            ?: error("Missing title for media $id")
        val altTitles = titles
            .filterNot { it.isAcronym }
            .sortedBy(MediaTitleDto::priority)
            .map { it.title.trim() }
            .filter { it.isNotEmpty() && !it.equals(mainTitle, ignoreCase = true) }
            .distinct()
        val labels = listOfNotNull(
            type.takeIf { it != "OTHER" }?.formatLabel(),
            demography.formatLabel(),
            contentRating.takeIf { it != "NORMAL" }?.let { if (it == "SUGGESTIVE") "Suggestive" else it },
        )
        val tagNames = tags.orEmpty()
            .filterNot(MediaTagDto::isSpoiler)
            .map { it.key.formatLabel() }
        val altTitlesPrefix = if (apiLang == "pt_br") "Títulos alternativos:\n" else "Alternative titles:\n"
        val yearLabel = if (apiLang == "pt_br") "Ano" else "Year"

        return SManga.create().apply {
            url = id
            title = mainTitle
            thumbnail_url = covers.firstOrNull(MediaCoverDto::isMainCover)?.url ?: covers.firstOrNull()?.url
            author = staffByRole("AUTHOR")
            artist = staffByRole("ARTIST")
            genre = (labels + tagNames).distinct().joinToString()
            description = listOfNotNull(
                synopsis.localized(apiLang),
                altTitles.takeIf(List<String>::isNotEmpty)?.joinToString("\n", prefix = altTitlesPrefix),
                startDate?.take(4)?.takeIf { it.length == 4 }?.let { "$yearLabel: $it" },
            ).joinToString("\n\n")
            status = when (this@MediaDetailsDto.status) {
                "RELEASING" -> SManga.ONGOING
                "FINISHED" -> SManga.COMPLETED
                "HIATUS" -> SManga.ON_HIATUS
                "CANCELLED" -> SManga.CANCELLED
                else -> SManga.UNKNOWN
            }
        }
    }
}

@Serializable
class MediaTagDto(
    val key: String,
    val isSpoiler: Boolean = false,
)

@Serializable
class MediaTitleDto(
    val title: String,
    val priority: Int = 0,
    val isAcronym: Boolean = false,
    val isMainTitle: Boolean = false,
)

@Serializable
class MediaCoverDto(
    val url: String,
    val isMainCover: Boolean = false,
)

@Serializable
class MediaStaffDto(
    val name: String,
    val role: String,
)

@Serializable
class ChapterDto(
    private val id: String,
    private val title: String? = null,
    private val number: Float,
    private val volume: String? = null,
    private val language: String,
    private val createdAt: String,
    val isExternal: Boolean = false,
    val flag: String = "OK",
    private val groups: List<GroupDto> = emptyList(),
    private val uploader: UploaderDto,
) {
    fun toSChapter(apiLang: String, tagLanguage: Boolean): SChapter {
        val chapterPrefix = if (apiLang == "pt_br") "Cap." else "Ch."
        val formattedNumber = number.toString().removeSuffix(".0")

        return SChapter.create().apply {
            url = id
            chapter_number = number
            name = buildString {
                volume?.trim()?.takeIf(String::isNotEmpty)?.let { append("Vol.$it ") }
                append("$chapterPrefix$formattedNumber")
                title?.trim()?.takeIf(String::isNotEmpty)?.let { append(" - $it") }
            }
            date_upload = Instant.tryParse(createdAt)
            scanlator = groups
                .map { it.name.trim() }
                .filter(String::isNotEmpty)
                .distinct()
                .takeIf(List<String>::isNotEmpty)
                ?.joinToString()
                ?: uploader.displayUsername.ifBlank { uploader.username }
                    .trim()
                    .takeIf(String::isNotEmpty)
                    ?.let { "@$it" }
            if (tagLanguage) {
                memo = buildJsonObject { put("mihon.lang", language.toMihonLanguage()) }
            }
        }
    }
}

@Serializable
class GroupDto(
    val name: String,
)

@Serializable
class UploaderDto(
    val username: String,
    val displayUsername: String,
)

@Serializable
class ChapterDetailsDto(
    val mediaId: String,
    val pages: List<PageDto>? = null,
)

@Serializable
class PageDto(
    val url: String,
)

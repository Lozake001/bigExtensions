package eu.kanade.tachiyomi.extension.en.onisaga

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import keiyoushi.utils.tryParse
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.time.Instant

private const val MEDIA_URL = "https://media.onisaga.com"
private const val COVER_WIDTH = "480"
private val GENERIC_TITLE_REGEX = Regex("""(?i)(vol\.?\s*[\d.]*\s*-?\s*)?(chapter|chap|ch)\.?\s*[\d.]+""")

fun coverUrl(slug: String): String = "$MEDIA_URL/api/covers/".toHttpUrl().newBuilder()
    .addPathSegment(slug)
    .addQueryParameter("w", COVER_WIDTH)
    .build()
    .toString()

@Serializable
class RpcDto<T>(val json: T)

@Serializable
class EmptyDto

@Serializable
class BrowseRequestDto(
    val sort: String,
    val medium: List<String>,
    val languages: List<String>? = null,
    val readable: Boolean,
    val limit: Int,
    val q: String? = null,
    val origin: List<String>? = null,
    val status: List<String>? = null,
    val demographic: List<String>? = null,
    val form: List<String>? = null,
    val year: YearDto? = null,
    val genres: TermsDto? = null,
    val themes: TermsDto? = null,
) {
    var cursor: String? = null
}

@Serializable
class YearDto(
    val from: Int? = null,
    val to: Int? = null,
)

@Serializable
class TermsDto(
    val include: List<String>,
    val exclude: List<String>,
)

@Serializable
class BrowseResultDto(
    val items: List<BrowseItemDto>,
    val nextCursor: String? = null,
)

@Serializable
class BrowseItemDto(
    private val id: String,
    private val slug: String,
    private val title: String,
) {
    fun toSManga() = SManga.create().apply {
        url = "/title/$slug"
        title = this@BrowseItemDto.title
        thumbnail_url = coverUrl(slug)
        memo = buildJsonObject {
            put("slug", slug)
            put("workId", id)
        }
    }
}

@Serializable
class WorkRefDto(
    val siteId: String,
    val slug: String,
    val workId: String,
)

@Serializable
class WorkLdDto(
    @SerialName("@type") private val type: String,
    val name: String,
    val image: String? = null,
    private val description: String? = null,
    private val alternateName: List<String> = emptyList(),
    private val author: List<PersonDto> = emptyList(),
    private val creator: List<PersonDto> = emptyList(),
    private val genre: List<String> = emptyList(),
) {
    val isWork get() = type == "ComicSeries" || type == "Book"

    val authors get() = author.joinToString { it.name }.ifEmpty { null }

    val artists get() = creator.joinToString { it.name }.ifEmpty { null }

    val genres get() = genre.joinToString().ifEmpty { null }

    val fullDescription get() = listOfNotNull(
        description?.trim()?.takeIf(String::isNotEmpty),
        alternateName.takeIf(List<String>::isNotEmpty)?.joinToString("\n", prefix = "Alternative titles:\n") { "- $it" },
    ).joinToString("\n\n")
}

@Serializable
class PersonDto(val name: String)

@Serializable
class LanguageSelectDto(
    val options: List<LanguageOptionDto>,
)

@Serializable
class LanguageOptionDto(val value: String)

@Serializable
class UnitListDto(
    val scope: ScopeDto,
    val unitIds: List<String>,
)

@Serializable
class ScopeDto(val language: String)

@Serializable
class ChapterIndexRequestDto(
    val workId: String,
    val lang: String,
    val order: String,
    val limit: Int,
    val cursor: String? = null,
)

@Serializable
class ChapterIndexDto(
    val items: List<ChapterDto>,
    val nextCursor: String? = null,
)

@Serializable
class ChapterDto(
    private val label: String,
    private val selection: SelectionDto,
    private val number: String? = null,
    private val title: String? = null,
    private val storyOrder: String? = null,
) {
    val order get() = storyOrder?.toDoubleOrNull() ?: 0.0

    fun toSChapter(slug: String, language: String?): SChapter? {
        val releaseId = selection.selectedReleaseId ?: return null
        val release = selection.candidates.firstOrNull { it.id == releaseId }
        val subtitle = title?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals(label, ignoreCase = true) && !GENERIC_TITLE_REGEX.matches(it)
        }

        return SChapter.create().apply {
            url = "/read/$slug/$releaseId"
            name = listOfNotNull(label, subtitle).joinToString(": ")
            chapter_number = number?.toFloatOrNull() ?: -1f
            date_upload = Instant.tryParse(release?.publishedAt)
            if (language != null) {
                memo = buildJsonObject { put("mihon.lang", if (language == "zh") "zh-Hans" else language) }
            }
        }
    }
}

@Serializable
class SelectionDto(
    val selectedReleaseId: String? = null,
    val candidates: List<CandidateDto> = emptyList(),
)

@Serializable
class CandidateDto(
    val id: String,
    val publishedAt: String? = null,
)

@Serializable
class ManifestDto(
    val releaseId: String,
    val pagesVersion: Int,
    val pages: List<PageDto>,
)

@Serializable
class PageDto(
    val ord: Int,
    val url: String,
)

@Serializable
class TermDto(
    val slug: String,
    val name: String,
    val group: String,
    val count: Int = 0,
)

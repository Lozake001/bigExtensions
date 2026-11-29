package eu.kanade.tachiyomi.extension.pt.otakyne

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import keiyoushi.utils.tryParseDate
import kotlinx.serialization.Serializable
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DATE_FORMAT = DateTimeFormatter.ofPattern("MMM dd, yyyy", Locale.ENGLISH)
private val CHAPTER_NUMBER_REGEX = Regex("""\d+(?:\.\d+)?""")

private fun String.toAbsoluteUrl(baseUrl: String) = if (startsWith("/")) baseUrl + this else this

@Serializable
class BookListDto(
    private val items: List<BookDto> = emptyList(),
    val hasMore: Boolean = false,
) {
    fun toSMangas(baseUrl: String) = items.map { it.toSManga(baseUrl) }
}

@Serializable
class BookDto(
    private val id: String,
    private val lang: String,
    private val name: String,
    private val title: String? = null,
    private val alternative: String? = null,
    private val author: String? = null,
    private val artist: String? = null,
    private val intro: String? = null,
    private val cover: String? = null,
    private val categories: List<String> = emptyList(),
    private val completed: Boolean = false,
    private val year: String? = null,
) {
    fun toSManga(baseUrl: String) = SManga.create().apply {
        url = "/manga/$lang/$id"
        title = this@BookDto.title?.takeIf(String::isNotBlank) ?: name
        thumbnail_url = cover?.takeIf(String::isNotBlank)?.toAbsoluteUrl(baseUrl)
        author = this@BookDto.author?.takeIf(String::isNotBlank)
        artist = this@BookDto.artist?.takeIf(String::isNotBlank)
        genre = categories.joinToString()
        description = listOfNotNull(
            intro?.trim()?.takeIf(String::isNotEmpty),
            alternative?.trim()?.takeIf(String::isNotEmpty)?.let { "Títulos alternativos: $it" },
            year?.takeIf(String::isNotBlank)?.let { "Ano: $it" },
        ).joinToString("\n\n")
        status = if (completed) SManga.COMPLETED else SManga.ONGOING
    }
}

@Serializable
class ChapterDto(
    private val id: String,
    private val label: String,
    private val title: String? = null,
    val order: Int = 0,
    private val locked: Boolean = false,
    private val date: String? = null,
) {
    val number get() = CHAPTER_NUMBER_REGEX.find(label)?.value?.toFloatOrNull() ?: -1f

    fun toSChapter(mangaUrl: String) = SChapter.create().apply {
        url = "${mangaUrl.replaceFirst("/manga/", "/ler/")}/$id"
        name = title?.trim()?.takeIf(String::isNotEmpty) ?: label
        chapter_number = number
        date_upload = DATE_FORMAT.tryParseDate(date)
        scanlator = if (locked) "Bloqueado" else null
    }
}

fun List<ChapterDto>.toSChapters(mangaUrl: String) = sortedWith(compareByDescending(ChapterDto::order).thenByDescending(ChapterDto::number))
    .map { it.toSChapter(mangaUrl) }

@Serializable
class ChapterPagesDto(
    private val pages: List<PageDto> = emptyList(),
) {
    fun imageUrls(baseUrl: String) = pages.mapNotNull { it.src?.takeIf(String::isNotBlank)?.toAbsoluteUrl(baseUrl) }
}

@Serializable
class PageDto(
    val src: String? = null,
)

@Serializable
class ErrorResponseDto(
    val error: ErrorDto,
)

@Serializable
class ErrorDto(
    val code: String? = null,
    val message: String? = null,
)

@Serializable
class CategoryDto(
    val id: String,
    val name: String,
)

@Serializable
class FilterDataDto(
    val categories: List<CategoryDto> = emptyList(),
    val years: List<String> = emptyList(),
)

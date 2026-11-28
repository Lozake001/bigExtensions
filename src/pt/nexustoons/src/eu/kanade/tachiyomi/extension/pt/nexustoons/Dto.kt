package eu.kanade.tachiyomi.extension.pt.nexustoons

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import keiyoushi.utils.parseAs
import keiyoushi.utils.tryParse
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
class EncryptedDto(
    @SerialName("d") val data: String,
    @SerialName("k") val key: Int = 0,
    @SerialName("v") val version: Int,
)

@Serializable
class MangaListDto(
    private val data: List<MangaEntryDto> = emptyList(),
    private val page: Int = 1,
    private val pages: Int = 1,
) {
    val mangas get() = data.map(MangaEntryDto::toSManga)

    val hasNextPage get() = page < pages
}

@Serializable
class MangaEntryDto(
    private val slug: String,
    private val title: String,
    private val coverImage: String? = null,
) {
    fun toSManga() = SManga.create().apply {
        url = "/manga/$slug"
        title = this@MangaEntryDto.title
        thumbnail_url = coverImage?.takeIf(String::isNotBlank)
    }
}

@Serializable
class MangaDto(
    private val slug: String,
    private val title: String,
    private val coverImage: String? = null,
    private val description: String? = null,
    private val author: String? = null,
    private val artist: String? = null,
    private val status: String? = null,
    private val type: String? = null,
    private val alternativeTitles: String? = null,
    private val releaseYear: Int? = null,
    private val categories: List<CategoryDto> = emptyList(),
    private val chapters: List<ChapterDto> = emptyList(),
) {
    fun toSManga() = SManga.create().apply {
        url = "/manga/$slug"
        title = this@MangaDto.title
        thumbnail_url = coverImage?.takeIf(String::isNotBlank)
        author = this@MangaDto.author?.takeIf(String::isNotBlank)
        artist = this@MangaDto.artist?.takeIf(String::isNotBlank)
        genre = (listOfNotNull(type?.takeIf(String::isNotBlank)?.replaceFirstChar(Char::uppercase)) + categories.map(CategoryDto::name))
            .distinct()
            .joinToString()
        description = listOfNotNull(
            this@MangaDto.description?.trim()?.takeIf(String::isNotEmpty),
            alternativeTitleList().takeIf(List<String>::isNotEmpty)?.joinToString(prefix = "Títulos alternativos: "),
            releaseYear?.let { "Ano: $it" },
        ).joinToString("\n\n")
        status = when (this@MangaDto.status) {
            "ongoing" -> SManga.ONGOING
            "completed" -> SManga.COMPLETED
            "hiatus" -> SManga.ON_HIATUS
            "cancelled" -> SManga.CANCELLED
            else -> SManga.UNKNOWN
        }
    }

    fun toSChapters(): List<SChapter> = chapters.map { it.toSChapter(slug) }.sortedByDescending(SChapter::chapter_number)

    private fun alternativeTitleList(): List<String> {
        val text = alternativeTitles?.trim().orEmpty()
        val titles = text.takeIf { it.startsWith('[') }
            ?.let { runCatching { it.parseAs<List<AlternativeTitleDto>>() }.getOrNull() }
            ?.map(AlternativeTitleDto::title)
            ?: listOf(text)

        return titles.map(String::trim).filter { it.isNotEmpty() && it != title }
    }
}

@Serializable
class AlternativeTitleDto(val title: String)

@Serializable
class CategoryDto(
    val id: Int,
    val name: String,
    val type: String? = null,
)

@Serializable
class ChapterDto(
    private val id: Int,
    private val number: String,
    private val title: String? = null,
    private val createdAt: String? = null,
    private val accessLevel: String? = null,
) {
    fun toSChapter(slug: String) = SChapter.create().apply {
        val label = title?.trim()?.takeIf(String::isNotEmpty)
        url = "/ler/$slug/$id"
        name = listOfNotNull("Capítulo ${number.removeSuffix(".0")}", label).joinToString(" - ")
        chapter_number = number.toFloatOrNull() ?: -1f
        date_upload = Instant.tryParse(createdAt)
        scanlator = if (accessLevel != null && accessLevel != "public") "VIP" else null
    }
}

@Serializable
class ChapterPagesDto(
    val pages: List<PageDto> = emptyList(),
)

@Serializable
class PageDto(
    val imageUrl: String,
    val pageNumber: Int,
)

package eu.kanade.tachiyomi.extension.pt.manhq

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import keiyoushi.utils.tryParse
import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
class SeriesListDto(
    val items: List<SeriesEntryDto> = emptyList(),
    val nextCursor: String? = null,
    private val pagination: PaginationDto? = null,
) {
    val hasMore get() = pagination?.hasMore ?: false
}

@Serializable
class PaginationDto(
    val hasMore: Boolean = false,
)

@Serializable
class SeriesEntryDto(
    private val id: String,
    private val title: String,
    val workType: String? = null,
) {
    fun toSManga(apiUrl: String) = SManga.create().apply {
        url = "/serie/$id"
        title = this@SeriesEntryDto.title
        thumbnail_url = "$apiUrl/public/series/$id/cover"
    }
}

@Serializable
class SeriesDto(
    private val id: String,
    private val title: String,
    private val description: String? = null,
    private val author: String? = null,
    private val artist: String? = null,
    private val status: String? = null,
    private val tags: String? = null,
    private val updatedAt: String? = null,
    val workType: String? = null,
    private val medias: List<ChapterDto> = emptyList(),
) {
    fun toSManga(apiUrl: String) = SManga.create().apply {
        url = "/serie/$id"
        title = this@SeriesDto.title
        thumbnail_url = "$apiUrl/public/series/$id/cover"
        author = this@SeriesDto.author?.trim()?.takeIf(String::isNotEmpty)
        artist = this@SeriesDto.artist?.trim()?.takeIf(String::isNotEmpty)
        description = this@SeriesDto.description?.trim()?.takeIf(String::isNotEmpty)
        genre = tags.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty).distinct().joinToString()
        status = when (this@SeriesDto.status?.trim()?.lowercase()) {
            "ongoing", "releasing", "em andamento" -> SManga.ONGOING
            "completed", "finished", "completo", "finalizado" -> SManga.COMPLETED
            "hiatus", "hiato" -> SManga.ON_HIATUS
            "cancelled", "canceled", "cancelado" -> SManga.CANCELLED
            else -> SManga.UNKNOWN
        }
    }

    fun toSChapters(): List<SChapter> = medias.filter(ChapterDto::isReady)
        .sortedByDescending(ChapterDto::number)
        .map { it.toSChapter(id) }
        .also { it.firstOrNull()?.date_upload = Instant.tryParse(updatedAt) }
}

@Serializable
class ChapterDto(
    private val id: String,
    val number: Float,
    private val title: String? = null,
    val isReady: Boolean = true,
) {
    fun toSChapter(seriesId: String) = SChapter.create().apply {
        url = "/reader/$seriesId/$id"
        name = title?.trim()?.takeIf(String::isNotEmpty) ?: "Capítulo ${number.toString().removeSuffix(".0")}"
        chapter_number = number
    }
}

@Serializable
class ChapterInfoDto(
    val pageCount: Int,
    val type: String? = null,
)

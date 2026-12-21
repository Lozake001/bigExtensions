package eu.kanade.tachiyomi.extension.all.yuukomangas

import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import keiyoushi.utils.tryParse
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jsoup.Jsoup
import kotlin.time.Instant

const val MANGA_ID_MEMO = "manga"

@Serializable
class MangaListDto(
    private val page: Int,
    private val limit: Int,
    private val total: Int,
    private val mangas: List<MangaDto>,
) {
    val genres get() = mangas.flatMap(MangaDto::genres)

    fun toMangasPage() = MangasPage(mangas.map(MangaDto::toSManga), page * limit < total)
}

@Serializable
class MangaDto(
    private val id: String,
    private val title: String,
    val language: String,
    @SerialName("genre") val genres: List<String>,
    private val description: String? = null,
    private val imageUrl: String? = null,
    private val status: String? = null,
    private val chapters: List<ChapterDto> = emptyList(),
) {
    fun toSManga() = SManga.create().apply {
        url = id
        title = this@MangaDto.title.trim()
        thumbnail_url = imageUrl?.ifEmpty { null }
        description = this@MangaDto.description?.toPlainText()
        genre = genres.joinToString()
        status = when (this@MangaDto.status) {
            "ongoing" -> SManga.ONGOING
            "completed" -> SManga.COMPLETED
            "hiatus" -> SManga.ON_HIATUS
            "dropped" -> SManga.CANCELLED
            else -> SManga.UNKNOWN
        }
    }

    fun toSChapterList() = chapters.sortedByDescending(ChapterDto::order).map { it.toSChapter(id) }

    private fun String.toPlainText(): String {
        if ("</" !in this && "<br" !in this) return trim()

        val body = Jsoup.parseBodyFragment(this).body()
        body.select("p").forEach { it.appendText("\n\n") }

        return body.wholeText().trim()
    }
}

@Serializable
class ChapterDto(
    @SerialName("id_cap") private val id: String,
    private val title: String,
    val order: Int,
    private val number: Float? = null,
    private val publishedAt: String? = null,
) {
    fun toSChapter(mangaId: String) = SChapter.create().apply {
        url = id
        name = title.trim()
        chapter_number = number ?: -1f
        date_upload = Instant.tryParse(publishedAt)
        memo = buildJsonObject { put(MANGA_ID_MEMO, mangaId) }
    }
}

@Serializable
class ChapterPagesDto(val pages: List<PageDto>)

@Serializable
class PageDto(val url: String)

@Serializable
class GenreListDto(val genres: List<String>)

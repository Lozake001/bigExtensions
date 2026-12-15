package eu.kanade.tachiyomi.extension.all.mangadex

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import keiyoushi.utils.tryParse
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Instant

private const val COVER_URL = "https://uploads.mangadex.org/covers"
private const val MAX_RESULTS = 10000

private fun Map<String, String>.localized(lang: String): String? = (this[lang] ?: this["en"] ?: values.firstOrNull())
    ?.trim()
    ?.takeIf(String::isNotEmpty)

private fun String.capitalized() = replaceFirstChar(Char::uppercase)

private fun String.toMihonLanguage() = when (val code = lowercase()) {
    "pt-br" -> "pt-BR"
    "es-la" -> "es-419"
    "zh" -> "zh-Hans"
    "zh-hk" -> "zh-Hant"
    else -> code
}

@Serializable
class MangaListDto(
    private val data: List<MangaDto>,
    private val limit: Int,
    private val offset: Int,
    private val total: Int,
) {
    val hasNextPage get() = offset + limit < minOf(total, MAX_RESULTS)

    fun toSMangas(lang: String) = data.map { it.toSManga(lang) }

    fun associateById() = data.associateBy(MangaDto::id)
}

@Serializable
class MangaResponseDto(val data: MangaDto)

@Serializable
class MangaDto(
    val id: String,
    private val attributes: MangaAttributesDto,
    private val relationships: List<RelationshipDto> = emptyList(),
) {
    private val coverUrl get() = relationships.firstOrNull { it.type == "cover_art" }?.attributes?.fileName?.let { "$COVER_URL/$id/$it" }

    private fun localizedTitle(lang: String) = attributes.title.localized(lang)
        ?: attributes.altTitles.firstNotNullOfOrNull { it.localized(lang) }
        ?: id

    private fun names(type: String) = relationships.filter { it.type == type }
        .mapNotNull { it.attributes?.name?.trim()?.takeIf(String::isNotEmpty) }
        .distinct()
        .takeIf(List<String>::isNotEmpty)
        ?.joinToString()

    fun toSManga(lang: String) = SManga.create().apply {
        url = id
        title = localizedTitle(lang)
        thumbnail_url = coverUrl?.let { "$it.512.jpg" }
    }

    fun toSMangaDetails(lang: String) = toSManga(lang).apply {
        val altTitles = attributes.altTitles
            .flatMap { titles -> listOfNotNull(titles[lang], titles["en"]) }
            .map(String::trim)
            .filter { it.isNotEmpty() && it != title }
            .distinct()
        val labels = listOfNotNull(
            attributes.contentRating?.takeIf { it != "safe" }?.capitalized(),
            attributes.publicationDemographic?.capitalized(),
        )
        thumbnail_url = coverUrl
        author = names("author")
        artist = names("artist")
        genre = (labels + attributes.tags.map(TagDto::name)).joinToString()
        description = listOfNotNull(
            attributes.description.localized(lang),
            altTitles.takeIf(List<String>::isNotEmpty)?.joinToString("\n", prefix = "Alternative titles:\n"),
            attributes.year?.let { "Year: $it" },
        ).joinToString("\n\n")
        status = when (attributes.status) {
            "ongoing" -> SManga.ONGOING
            "completed" -> SManga.COMPLETED
            "hiatus" -> SManga.ON_HIATUS
            "cancelled" -> SManga.CANCELLED
            else -> SManga.UNKNOWN
        }
    }
}

@Serializable
class MangaAttributesDto(
    val title: Map<String, String> = emptyMap(),
    val altTitles: List<Map<String, String>> = emptyList(),
    val description: Map<String, String> = emptyMap(),
    val publicationDemographic: String? = null,
    val status: String? = null,
    val year: Int? = null,
    val contentRating: String? = null,
    val tags: List<TagDto> = emptyList(),
)

@Serializable
class RelationshipDto(
    val id: String,
    val type: String,
    val attributes: RelationshipAttributesDto? = null,
)

@Serializable
class RelationshipAttributesDto(
    val name: String? = null,
    val fileName: String? = null,
)

@Serializable
class TagListDto(val data: List<TagDto>)

@Serializable
class TagDto(
    val id: String,
    private val attributes: TagAttributesDto,
) {
    val name get() = attributes.name.localized("en").orEmpty()

    val group get() = attributes.group
}

@Serializable
class TagAttributesDto(
    val name: Map<String, String>,
    val group: String,
)

@Serializable
class ChapterListDto(
    private val data: List<ChapterDto>,
    private val limit: Int,
    private val offset: Int,
    private val total: Int,
) {
    val hasNextPage get() = offset + limit < minOf(total, MAX_RESULTS)

    fun toSChapters(now: Long, tagLanguage: Boolean) = data.filter { it.isReadable(now) }.map { it.toSChapter(tagLanguage) }

    fun mangaIds(now: Long) = data.filter { it.isReadable(now) }.mapNotNull(ChapterDto::mangaId).distinct()
}

@Serializable
class ChapterDto(
    private val id: String,
    private val attributes: ChapterAttributesDto,
    private val relationships: List<RelationshipDto> = emptyList(),
) {
    val mangaId get() = relationships.firstOrNull { it.type == "manga" }?.id

    fun isReadable(now: Long) = !attributes.isUnavailable &&
        attributes.externalUrl == null &&
        Instant.tryParse(attributes.publishAt) <= now

    fun toSChapter(tagLanguage: Boolean) = SChapter.create().apply {
        val number = listOfNotNull(
            attributes.volume?.takeIf(String::isNotBlank)?.let { "Vol.$it" },
            attributes.chapter?.takeIf(String::isNotBlank)?.let { "Ch.$it" },
        ).joinToString(" ")
        val label = attributes.title?.trim()?.takeIf(String::isNotEmpty)
        url = id
        name = listOfNotNull(number.takeIf(String::isNotEmpty), label).joinToString(" - ").ifEmpty { "Oneshot" }
        chapter_number = attributes.chapter?.toFloatOrNull() ?: -1f
        date_upload = Instant.tryParse(attributes.publishAt)
        scanlator = relationships.filter { it.type == "scanlation_group" }
            .mapNotNull { it.attributes?.name?.trim()?.takeIf(String::isNotEmpty) }
            .takeIf(List<String>::isNotEmpty)
            ?.joinToString()
        val language = attributes.translatedLanguage
        if (tagLanguage && language != null) {
            memo = buildJsonObject { put("mihon.lang", language.toMihonLanguage()) }
        }
    }
}

@Serializable
class ChapterAttributesDto(
    val volume: String? = null,
    val chapter: String? = null,
    val title: String? = null,
    val externalUrl: String? = null,
    val publishAt: String? = null,
    val isUnavailable: Boolean = false,
    val translatedLanguage: String? = null,
)

@Serializable
class AtHomeDto(
    private val baseUrl: String,
    private val chapter: AtHomeChapterDto,
) {
    val imageUrls get() = chapter.data.map { "$baseUrl/data/${chapter.hash}/$it" }
}

@Serializable
class AtHomeChapterDto(
    val hash: String,
    val data: List<String>,
)

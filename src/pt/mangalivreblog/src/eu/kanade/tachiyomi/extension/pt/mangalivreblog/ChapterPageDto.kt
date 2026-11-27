package eu.kanade.tachiyomi.extension.pt.mangalivreblog

import kotlinx.serialization.Serializable

@Serializable
class ChapterPageDto(
    val list: String,
    val offset: Int,
    val total: Int,
)

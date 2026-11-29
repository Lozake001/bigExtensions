package eu.kanade.tachiyomi.extension.pt.manhq

import eu.kanade.tachiyomi.source.model.Filter

open class OptionFilter(name: String, private val options: List<Pair<String, String>>) : Filter.Select<String>(name, options.map { it.first }.toTypedArray()) {
    val selected get() = options[state].second
}

class ListFilter :
    OptionFilter(
        "Lista",
        listOf(
            "Mais populares" to "popular",
            "Em alta" to "trending",
            "Atualizados recentemente" to "updated",
            "Adicionados recentemente" to "recent",
        ),
    )

class TypeFilter :
    OptionFilter(
        "Tipo",
        listOf(
            "Todos" to "",
            "Mangá" to "manga",
            "Manhwa" to "manhwa",
            "Webtoon" to "webtoon",
            "HQ" to "comic",
        ),
    )

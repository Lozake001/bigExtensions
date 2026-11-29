package eu.kanade.tachiyomi.extension.pt.otakyne

import eu.kanade.tachiyomi.source.model.Filter
import okhttp3.HttpUrl

interface UrlFilter {
    fun addToUrl(url: HttpUrl.Builder)
}

open class SelectFilter(
    name: String,
    private val parameter: String,
    private val options: List<Pair<String, String>>,
) : Filter.Select<String>(name, options.map { it.first }.toTypedArray()),
    UrlFilter {
    override fun addToUrl(url: HttpUrl.Builder) {
        options.getOrNull(state)?.second?.takeIf(String::isNotEmpty)?.let { url.addQueryParameter(parameter, it) }
    }
}

class SortFilter :
    SelectFilter(
        "Ordenar por",
        "sort",
        listOf(
            "Populares" to "",
            "Atualizados" to "update",
            "Melhor avaliados" to "rating",
            "Mais vistos" to "views",
            "A–Z" to "name",
        ),
    )

class StatusFilter :
    SelectFilter(
        "Status",
        "status",
        listOf(
            "Todos" to "",
            "Em andamento" to "ongoing",
            "Completos" to "completed",
        ),
    )

class GenreFilter(categories: List<CategoryDto>) : SelectFilter("Gênero", "genre", listOf("Todos" to "") + categories.map { it.name to it.id })

class YearFilter(years: List<String>) : SelectFilter("Ano", "year", listOf("Todos" to "") + years.map { it to it })

class LetterFilter :
    SelectFilter(
        "Letra inicial",
        "letter",
        listOf("Todas" to "", "0-9" to "0-9") + ('A'..'Z').map { it.toString() to it.toString() },
    )

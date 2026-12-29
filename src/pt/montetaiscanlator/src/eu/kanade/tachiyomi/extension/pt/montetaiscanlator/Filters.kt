package eu.kanade.tachiyomi.extension.pt.montetaiscanlator

import eu.kanade.tachiyomi.source.model.Filter
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl

open class SelectFilter(
    name: String,
    private val parameter: String,
    private val options: List<Pair<String, String>>,
    state: Int = 0,
) : Filter.Select<String>(name, options.map { it.first }.toTypedArray(), state) {
    fun addToUrl(builder: HttpUrl.Builder) {
        options[state].second.takeIf(String::isNotEmpty)?.let { builder.addQueryParameter(parameter, it) }
    }
}

class SortFilter(default: String = "views") :
    SelectFilter(
        "Ordenar por",
        "mt_sort",
        SORT_OPTIONS,
        SORT_OPTIONS.indexOfFirst { it.second == default },
    )

private val SORT_OPTIONS = listOf(
    "Mais vistas" to "views",
    "Últimas atualizações" to "latest",
    "Em alta na semana" to "trending",
    "Melhor avaliadas" to "rating",
    "Adicionadas recentemente" to "new-manga",
    "Nome: A-Z" to "alphabet",
)

class StatusFilter :
    SelectFilter(
        "Status",
        "mt_status",
        listOf(
            "Todos" to "",
            "Em andamento" to "on-going",
            "Concluída" to "end",
            "Cancelada" to "canceled",
            "Em pausa" to "on-hold",
        ),
    )

class TypeFilter :
    SelectFilter(
        "Formato",
        "mt_type",
        listOf(
            "Todos" to "",
            "Mangá" to "manga",
            "Manhwa" to "manhwa",
            "Manhua" to "manhua",
            "Webtoon" to "webtoon",
        ),
    )

class GenreFilter(genres: List<GenreDto>) : SelectFilter("Gênero", "mt_genre", listOf("Todos" to "") + genres.map { it.name to it.slug })

@Serializable
class GenreDto(
    val name: String,
    val slug: String,
)

package eu.kanade.tachiyomi.extension.pt.astratoons

import eu.kanade.tachiyomi.source.model.Filter
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl

interface UrlFilter {
    fun addToUrl(builder: HttpUrl.Builder)
}

open class SelectFilter(
    name: String,
    private val parameter: String,
    private val options: List<Pair<String, String>>,
    state: Int = 0,
) : Filter.Select<String>(name, options.map { it.first }.toTypedArray(), state),
    UrlFilter {
    override fun addToUrl(builder: HttpUrl.Builder) {
        options[state].second.takeIf(String::isNotEmpty)?.let { builder.addQueryParameter(parameter, it) }
    }
}

class SortFilter(default: String = "vistas") :
    SelectFilter(
        "Ordenar por",
        "ordem",
        SORT_OPTIONS,
        SORT_OPTIONS.indexOfFirst { it.second == default },
    )

private val SORT_OPTIONS = listOf(
    "Mais vistas" to "vistas",
    "Atualizadas agora" to "atualizadas",
    "Adicionadas recentemente" to "novas",
    "Melhor nota" to "nota",
    "Mais capítulos" to "capitulos",
    "Título (A-Z)" to "az",
    "Título (Z-A)" to "za",
)

class TypeFilter :
    SelectFilter(
        "Tipo",
        "tipo",
        listOf(
            "Todos" to "",
            "Manhwa" to "MH",
            "Manhua" to "MU",
            "Webtoon" to "WT",
        ),
    )

class CheckBoxOption(name: String, val value: String) : Filter.CheckBox(name)

open class CheckBoxGroup(
    name: String,
    private val parameter: String,
    options: List<Pair<String, String>>,
) : Filter.Group<CheckBoxOption>(name, options.map { CheckBoxOption(it.first, it.second) }),
    UrlFilter {
    override fun addToUrl(builder: HttpUrl.Builder) {
        state.filter { it.state }.forEach { builder.addQueryParameter(parameter, it.value) }
    }
}

class StatusFilter :
    CheckBoxGroup(
        "Status",
        "status",
        listOf(
            "Em andamento" to "OG",
            "Completo" to "CP",
            "Hiato" to "HT",
            "Cancelado" to "CL",
        ),
    )

class GenreFilter(genres: List<GenreDto>) : CheckBoxGroup("Gêneros", "genero", genres.map { it.name to it.slug })

@Serializable
class GenreDto(
    val name: String,
    val slug: String,
)

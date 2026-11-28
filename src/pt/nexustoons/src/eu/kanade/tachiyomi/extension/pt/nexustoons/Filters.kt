package eu.kanade.tachiyomi.extension.pt.nexustoons

import eu.kanade.tachiyomi.source.model.Filter
import okhttp3.HttpUrl

interface UrlFilter {
    fun addToUrl(url: HttpUrl.Builder)
}

class SortFilter :
    Filter.Sort("Ordenar por", OPTIONS.map { it.first }.toTypedArray(), Selection(0, false)),
    UrlFilter {
    override fun addToUrl(url: HttpUrl.Builder) {
        val selection = state ?: Selection(0, false)
        url.addQueryParameter("sortBy", OPTIONS[selection.index].second)
        url.addQueryParameter("sortOrder", if (selection.ascending) "asc" else "desc")
    }

    companion object {
        private val OPTIONS = listOf(
            "Atualização" to "updatedAt",
            "Último lançamento" to "lastChapterAt",
            "Visualizações" to "views",
            "Avaliação" to "rating",
            "Adicionado" to "createdAt",
            "Capítulos" to "chapters",
            "Ano" to "releaseYear",
            "Título" to "title",
        )
    }
}

class OptionCheckBox(name: String, val value: String) : Filter.CheckBox(name)

open class OptionGroup(
    name: String,
    private val parameter: String,
    options: List<Pair<String, String>>,
) : Filter.Group<OptionCheckBox>(name, options.map { OptionCheckBox(it.first, it.second) }),
    UrlFilter {
    val selected get() = state.filter(OptionCheckBox::state).map(OptionCheckBox::value)

    override fun addToUrl(url: HttpUrl.Builder) {
        selected.takeIf(List<String>::isNotEmpty)?.let { url.addQueryParameter(parameter, it.joinToString(",")) }
    }
}

class StatusFilter :
    OptionGroup(
        "Status",
        "status",
        listOf(
            "Em andamento" to "ongoing",
            "Completo" to "completed",
            "Hiato" to "hiatus",
            "Cancelado" to "cancelled",
        ),
    )

class TypeFilter : OptionGroup("Tipo", "type", TYPES) {
    override fun addToUrl(url: HttpUrl.Builder) {
        url.addQueryParameter("type", selected.ifEmpty { TYPES.map { it.second } }.joinToString(","))
    }

    companion object {
        val TYPES = listOf(
            "Mangá" to "manga",
            "Manhwa" to "manhwa",
            "Manhua" to "manhua",
            "Webtoon" to "webtoon",
            "Comic" to "comic",
            "Web comic" to "web comic",
            "Doujinshi" to "doujinshi",
            "Oneshot" to "oneshot",
        )
    }
}

class CategoryTriState(name: String, val id: Int) : Filter.TriState(name)

class CategoryFilter(name: String, private val parameter: String, categories: List<CategoryDto>) :
    Filter.Group<CategoryTriState>(name, categories.map { CategoryTriState(it.name, it.id) }),
    UrlFilter {
    val excluded get() = state.filter { it.isExcluded() }.map { it.id }

    override fun addToUrl(url: HttpUrl.Builder) {
        state.filter { it.isIncluded() }
            .takeIf { it.isNotEmpty() }
            ?.let { included -> url.addQueryParameter(parameter, included.joinToString(",") { it.id.toString() }) }
    }
}

class CategoryModeFilter :
    Filter.Select<String>("Combinar gêneros e temas", arrayOf("Qualquer um", "Todos")),
    UrlFilter {
    override fun addToUrl(url: HttpUrl.Builder) {
        url.addQueryParameter("categoryMode", if (state == 1) "and" else "or")
    }
}

class AdultFilter :
    Filter.CheckBox("Incluir conteúdo +18"),
    UrlFilter {
    override fun addToUrl(url: HttpUrl.Builder) {
        if (state) url.addQueryParameter("includeNsfw", "true")
    }
}

package eu.kanade.tachiyomi.extension.pt.acervoeremita

import eu.kanade.tachiyomi.source.model.Filter
import okhttp3.HttpUrl

interface UrlFilter {
    fun addToUrl(builder: HttpUrl.Builder)
}

class SortFilter(state: Int = 0) :
    Filter.Select<String>("Ordenar por", SORT_OPTIONS.map { it.name }.toTypedArray(), state),
    UrlFilter {
    override fun addToUrl(builder: HttpUrl.Builder) {
        val option = SORT_OPTIONS[state]
        builder.addQueryParameter("sort", option.sort)
        builder.addQueryParameter("dir", option.dir)
    }
}

private class SortOption(val name: String, val sort: String, val dir: String)

private val SORT_OPTIONS = listOf(
    SortOption("Relevância", "relevance", "desc"),
    SortOption("Lançamentos recentes", "release", "desc"),
    SortOption("Lançamentos antigos", "release", "asc"),
)

class CategoryTriState(name: String, val slug: String) : Filter.TriState(name)

class CategoryFilter(categories: List<CategoryDto>) :
    Filter.Group<CategoryTriState>("Categorias", categories.map { CategoryTriState(it.name, it.slug) }),
    UrlFilter {
    override fun addToUrl(builder: HttpUrl.Builder) {
        state.forEach {
            when {
                it.isIncluded() -> builder.addQueryParameter("categories", it.slug)
                it.isExcluded() -> builder.addQueryParameter("excluded_categories", it.slug)
            }
        }
    }
}

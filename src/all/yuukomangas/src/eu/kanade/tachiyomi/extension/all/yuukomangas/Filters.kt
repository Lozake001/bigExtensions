package eu.kanade.tachiyomi.extension.all.yuukomangas

import eu.kanade.tachiyomi.source.model.Filter
import okhttp3.HttpUrl

interface UrlFilter {
    fun addToUrl(builder: HttpUrl.Builder)
}

open class SelectFilter(
    name: String,
    private val parameter: String,
    private val options: List<Pair<String, String>>,
) : Filter.Select<String>(name, options.map(Pair<String, String>::first).toTypedArray()),
    UrlFilter {
    override fun addToUrl(builder: HttpUrl.Builder) {
        val value = options[state].second
        if (value.isNotEmpty()) builder.addQueryParameter(parameter, value)
    }
}

class SortFilter :
    SelectFilter(
        "Sort by",
        "sort",
        listOf(
            "Recently added" to "",
            "Recently updated" to UPDATED,
            "Most viewed" to POPULAR,
        ),
    ) {
    companion object {
        const val POPULAR = "popular"
        const val UPDATED = "recently_updated"
    }
}

class GenreFilter(genres: List<String>) : SelectFilter("Genre", "genre", listOf("All" to "") + genres.map { it to it })

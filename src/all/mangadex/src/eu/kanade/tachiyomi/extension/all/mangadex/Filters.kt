package eu.kanade.tachiyomi.extension.all.mangadex

import eu.kanade.tachiyomi.source.model.Filter
import okhttp3.HttpUrl

interface UrlFilter {
    fun addToUrl(url: HttpUrl.Builder)
}

class SortFilter :
    Filter.Sort("Sort by", OPTIONS.map { it.first }.toTypedArray(), Selection(0, false)),
    UrlFilter {
    override fun addToUrl(url: HttpUrl.Builder) {
        val selection = state ?: Selection(0, false)
        url.addQueryParameter("order[${OPTIONS[selection.index].second}]", if (selection.ascending) "asc" else "desc")
    }

    companion object {
        private val OPTIONS = listOf(
            "Follows" to "followedCount",
            "Best match" to "relevance",
            "Latest upload" to "latestUploadedChapter",
            "Rating" to "rating",
            "Recently added" to "createdAt",
            "Title" to "title",
            "Year" to "year",
        )
    }
}

class OptionCheckBox(name: String, val value: String, state: Boolean) : Filter.CheckBox(name, state)

open class OptionGroup(
    name: String,
    private val parameter: String,
    options: List<Pair<String, String>>,
    defaults: List<String> = emptyList(),
) : Filter.Group<OptionCheckBox>(name, options.map { OptionCheckBox(it.first, it.second, it.second in defaults) }),
    UrlFilter {
    override fun addToUrl(url: HttpUrl.Builder) {
        state.filter(OptionCheckBox::state).forEach { url.addQueryParameter(parameter, it.value) }
    }
}

class ContentRatingFilter : OptionGroup("Content rating", "contentRating[]", RATINGS, DEFAULTS) {
    companion object {
        val RATINGS = listOf(
            "Safe" to "safe",
            "Suggestive" to "suggestive",
            "Erotica" to "erotica",
            "Pornographic" to "pornographic",
        )
        val DEFAULTS = listOf("safe", "suggestive", "erotica")
    }
}

class StatusFilter :
    OptionGroup(
        "Status",
        "status[]",
        listOf(
            "Ongoing" to "ongoing",
            "Completed" to "completed",
            "Hiatus" to "hiatus",
            "Cancelled" to "cancelled",
        ),
    )

class DemographicFilter :
    OptionGroup(
        "Publication demographic",
        "publicationDemographic[]",
        listOf(
            "Shounen" to "shounen",
            "Shoujo" to "shoujo",
            "Seinen" to "seinen",
            "Josei" to "josei",
            "None" to "none",
        ),
    )

class OriginalLanguageFilter :
    OptionGroup(
        "Original language",
        "originalLanguage[]",
        listOf(
            "Japanese (Manga)" to "ja",
            "Korean (Manhwa)" to "ko",
            "Chinese (Manhua)" to "zh",
            "Chinese, Traditional (Manhua)" to "zh-hk",
            "English" to "en",
            "Portuguese (Brazil)" to "pt-br",
            "Spanish" to "es",
            "Spanish (Latin America)" to "es-la",
            "French" to "fr",
            "Indonesian" to "id",
            "Vietnamese" to "vi",
            "Thai" to "th",
            "Russian" to "ru",
        ),
    )

class TagTriState(name: String, val id: String) : Filter.TriState(name)

class TagFilter(name: String, tags: List<TagDto>) :
    Filter.Group<TagTriState>(name, tags.map { TagTriState(it.name, it.id) }),
    UrlFilter {
    override fun addToUrl(url: HttpUrl.Builder) {
        state.filter { it.isIncluded() }.forEach { url.addQueryParameter("includedTags[]", it.id) }
        state.filter { it.isExcluded() }.forEach { url.addQueryParameter("excludedTags[]", it.id) }
    }
}

class TagModeFilter(name: String, private val parameter: String, default: Int) :
    Filter.Select<String>(name, arrayOf("All (and)", "Any (or)"), default),
    UrlFilter {
    override fun addToUrl(url: HttpUrl.Builder) {
        url.addQueryParameter(parameter, if (state == 1) "OR" else "AND")
    }
}

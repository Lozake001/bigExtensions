package eu.kanade.tachiyomi.extension.en.onisaga

import eu.kanade.tachiyomi.source.model.Filter

class SortFilter : Filter.Select<String>("Sort by", OPTIONS.map { it.first }.toTypedArray()) {
    val selected get() = OPTIONS[state].second

    companion object {
        private val OPTIONS = listOf(
            "Default" to null,
            "Best match" to "relevance",
            "Latest update" to "updated",
            "Newest on the site" to "new",
            "First published" to "published",
            "Title A-Z" to "title",
        )
    }
}

class CheckBoxOption(name: String, val value: String) : Filter.CheckBox(name)

open class CheckBoxGroup(name: String, options: List<Pair<String, String>>) : Filter.Group<CheckBoxOption>(name, options.map { CheckBoxOption(it.first, it.second) }) {
    val selected get() = state.filter(CheckBoxOption::state).map(CheckBoxOption::value).ifEmpty { null }
}

class OriginFilter :
    CheckBoxGroup(
        "Origin",
        listOf(
            "Manga" to "manga",
            "Manhwa" to "manhwa",
            "Manhua" to "manhua",
            "Comic" to "comic",
            "Other Asian" to "other_asian",
            "OEL" to "oel",
            "Other" to "other",
        ),
    )

class StatusFilter :
    CheckBoxGroup(
        "Status",
        listOf(
            "Announced" to "announced",
            "Publishing" to "releasing",
            "On hiatus" to "hiatus",
            "Completed" to "completed",
            "Cancelled" to "cancelled",
            "Unknown" to "unknown",
        ),
    )

class DemographicFilter :
    CheckBoxGroup(
        "Demographic",
        listOf(
            "Shounen" to "shounen",
            "Shoujo" to "shoujo",
            "Seinen" to "seinen",
            "Josei" to "josei",
            "Kodomo" to "kodomo",
        ),
    )

class FormatFilter :
    CheckBoxGroup(
        "Format",
        listOf(
            "Serial" to "serial",
            "One-shot" to "oneshot",
            "Anthology" to "anthology",
            "Doujinshi" to "doujinshi",
            "Artbook" to "artbook",
        ),
    )

class YearFromFilter : Filter.Text("Year from")

class YearToFilter : Filter.Text("Year to")

class TermTriState(name: String, val slug: String) : Filter.TriState(name)

open class TermFilter(name: String, terms: List<TermDto>) : Filter.Group<TermTriState>(name, terms.map { TermTriState(it.name, it.slug) }) {
    fun toTerms(): TermsDto? {
        val include = state.filter { it.isIncluded() }.map { it.slug }
        val exclude = state.filter { it.isExcluded() }.map { it.slug }

        return TermsDto(include, exclude).takeIf { include.isNotEmpty() || exclude.isNotEmpty() }
    }
}

class GenreFilter(terms: List<TermDto>) : TermFilter("Genres", terms)

class ThemeFilter(terms: List<TermDto>) : TermFilter("Themes", terms)

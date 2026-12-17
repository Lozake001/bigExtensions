package eu.kanade.tachiyomi.extension.all.taiyo

import eu.kanade.tachiyomi.source.model.Filter

interface SearchFilter {
    fun applyTo(builder: SearchFilterBuilder)
}

class SearchFilterBuilder(
    var sort: List<SortDto>? = null,
    var types: List<String>? = null,
    var statuses: List<String>? = null,
    var contentRatings: List<String>? = null,
    var demographics: List<String>? = null,
    var origins: List<String>? = null,
    var languages: List<String>? = null,
    var includedTags: MutableList<String> = mutableListOf(),
    var excludedTags: MutableList<String> = mutableListOf(),
    var matchAnyTag: Boolean = false,
    var year: Int? = null,
    var hasChaptersOnly: Boolean = false,
) {
    fun toRequest(
        query: String,
        page: Int,
        perPage: Int,
        apiLang: String?,
        defaultRatings: List<String>,
        hasFilters: Boolean,
    ): SearchRequestDto {
        val selectedLanguages = if (apiLang != null) listOf(apiLang) else languages
        val selectedRatings = contentRatings?.takeIf(List<String>::isNotEmpty)
            ?: defaultRatings.takeIf { !hasFilters }
        val excluded = excludedTags.filterNot(includedTags::contains).takeIf(List<String>::isNotEmpty)
        val included = includedTags.takeIf(List<String>::isNotEmpty)
        val tagsFilter = if (included != null || excluded != null) {
            ArrayFilterDto(
                hasAll = included?.takeIf { !matchAnyTag },
                hasAny = included?.takeIf { matchAnyTag },
                hasNone = excluded,
            )
        } else {
            null
        }
        val dateFilter = year?.let {
            DateFilterDto(between = listOf("$it-01-01T00:00:00.000Z", "$it-12-31T23:59:59.999Z"))
        }
        val chapterCountFilter = if (hasChaptersOnly && selectedLanguages == null) {
            IntFilterDto(gte = 1)
        } else {
            null
        }
        val filter = SearchFilterDto(
            type = types?.let(::StringFilterDto),
            status = statuses?.let(::StringFilterDto),
            contentRating = selectedRatings?.let(::StringFilterDto),
            demography = demographics?.let(::StringFilterDto),
            countryOfOrigin = origins?.let(::StringFilterDto),
            chapterLanguages = selectedLanguages?.let { ArrayFilterDto(hasAny = it) },
            tags = tagsFilter,
            startDate = dateFilter,
            chapterCount = chapterCountFilter,
        )
        val currentSort = sort
        val resolvedSort = when {
            currentSort != null -> currentSort.takeIf(List<SortDto>::isNotEmpty)
                ?: if (query.isNotEmpty()) emptyList() else DEFAULT_SORT
            query.isNotEmpty() -> emptyList()
            else -> DEFAULT_SORT
        }

        return SearchRequestDto(
            q = query,
            filter = filter,
            sort = resolvedSort,
            page = page,
            perPage = perPage,
        )
    }

    companion object {
        val DEFAULT_SORT = listOf(SortDto("libraryCount", "desc"))
    }
}

class SortFilter :
    Filter.Sort("Sort by", OPTIONS.map(Pair<String, String>::first).toTypedArray(), Selection(0, false)),
    SearchFilter {
    override fun applyTo(builder: SearchFilterBuilder) {
        val selection = state ?: Selection(0, false)
        val field = OPTIONS[selection.index].second
        builder.sort = if (field.isEmpty()) {
            emptyList()
        } else {
            listOf(SortDto(field, if (selection.ascending) "asc" else "desc"))
        }
    }

    companion object {
        private val OPTIONS = listOf(
            "Followers" to "libraryCount",
            "Relevance" to "",
            "Recently added" to "createdAt",
            "Last updated" to "updatedAt",
            "Chapters" to "chapterCount",
            "Title" to "mainTitle",
            "Year" to "startDate",
        )
    }
}

class OptionCheckBox(name: String, val value: String, state: Boolean = false) : Filter.CheckBox(name, state)

open class OptionGroup(
    name: String,
    options: List<Pair<String, String>>,
    defaults: List<String> = emptyList(),
    private val assign: SearchFilterBuilder.(List<String>) -> Unit,
) : Filter.Group<OptionCheckBox>(name, options.map { OptionCheckBox(it.first, it.second, it.second in defaults) }),
    SearchFilter {
    override fun applyTo(builder: SearchFilterBuilder) {
        val selected = state.filter(OptionCheckBox::state).map(OptionCheckBox::value)
        if (selected.isNotEmpty()) builder.assign(selected)
    }
}

class ContentRatingFilter : OptionGroup("Content rating", RATINGS, DEFAULTS, { contentRatings = it }) {
    companion object {
        val RATINGS = listOf(
            "Normal" to "NORMAL",
            "Suggestive" to "SUGGESTIVE",
            "NSFW" to "NSFW",
            "NSFL" to "NSFL",
        )
        val DEFAULTS = listOf("NORMAL", "SUGGESTIVE", "NSFW")
        val ALL = listOf("NORMAL", "SUGGESTIVE", "NSFW", "NSFL")
    }
}

class TypeFilter :
    OptionGroup(
        "Type",
        listOf(
            "Manga" to "MANGA",
            "Manhwa" to "MANHWA",
            "Manhua" to "MANHUA",
            "Light Novel" to "LIGHT_NOVEL",
            "Other" to "OTHER",
        ),
        assign = { types = it },
    )

class StatusFilter :
    OptionGroup(
        "Status",
        listOf(
            "Ongoing" to "RELEASING",
            "Completed" to "FINISHED",
            "Not yet released" to "NOT_YET_RELEASED",
            "Hiatus" to "HIATUS",
            "Cancelled" to "CANCELLED",
        ),
        assign = { statuses = it },
    )

class DemographicFilter :
    OptionGroup(
        "Demographic",
        listOf(
            "Shounen" to "SHOUNEN",
            "Shoujo" to "SHOUJO",
            "Seinen" to "SEINEN",
            "Josei" to "JOSEI",
        ),
        assign = { demographics = it },
    )

class OriginFilter :
    OptionGroup(
        "Country of origin",
        listOf(
            "Japan" to "JAPAN",
            "South Korea" to "KOREA",
            "China" to "CHINA",
            "United States" to "USA",
            "France" to "FRANCE",
            "Brazil" to "BRAZIL",
        ),
        assign = { origins = it },
    )

class LanguageFilter :
    OptionGroup(
        "Chapter language",
        listOf(
            "Portuguese (Brazil)" to "pt_br",
            "Portuguese (Portugal)" to "pt_pt",
            "English" to "en",
            "French" to "fr",
        ),
        assign = { languages = it },
    )

class TagTriState(name: String, val key: String) : Filter.TriState(name)

open class TagGroup(name: String, tags: List<Pair<String, String>>) :
    Filter.Group<TagTriState>(name, tags.map { TagTriState(it.first, it.second) }),
    SearchFilter {
    override fun applyTo(builder: SearchFilterBuilder) {
        state.forEach { tag ->
            when (tag.state) {
                Filter.TriState.STATE_INCLUDE -> builder.includedTags += tag.key
                Filter.TriState.STATE_EXCLUDE -> builder.excludedTags += tag.key
            }
        }
    }
}

class GenreFilter : TagGroup("Genres", GENRES)

class FormatFilter : TagGroup("Format", FORMATS)

class TagModeFilter :
    Filter.Select<String>("Included tags mode", arrayOf("All (AND)", "Any (OR)")),
    SearchFilter {
    override fun applyTo(builder: SearchFilterBuilder) {
        builder.matchAnyTag = state == 1
    }
}

class YearFilter :
    Filter.Text("Release year"),
    SearchFilter {
    override fun applyTo(builder: SearchFilterBuilder) {
        builder.year = state.trim().toIntOrNull()?.takeIf { it in 1900..2100 }
    }
}

class HasChaptersFilter :
    Filter.CheckBox("Only titles with chapters"),
    SearchFilter {
    override fun applyTo(builder: SearchFilterBuilder) {
        builder.hasChaptersOnly = state
    }
}

val GENRES = listOf(
    "Action" to "ACTION",
    "Adventure" to "ADVENTURE",
    "Boys' Love" to "BOYS_LOVE",
    "Comedy" to "COMEDY",
    "Crime" to "CRIME",
    "Drama" to "DRAMA",
    "Fantasy" to "FANTASY",
    "Girls' Love" to "GIRLS_LOVE",
    "Historical" to "HISTORICAL",
    "Horror" to "HORROR",
    "Isekai" to "ISEKAI",
    "Magical Girls" to "MAGICAL_GIRLS",
    "Mecha" to "MECHA",
    "Medical" to "MEDICAL",
    "Mystery" to "MYSTERY",
    "Philosophical" to "PHILOSOPHICAL",
    "Psychological" to "PSYCHOLOGICAL",
    "Romance" to "ROMANCE",
    "Sci-Fi" to "SCI_FI",
    "Slice of Life" to "SLICE_OF_LIFE",
    "Sports" to "SPORTS",
    "Superhero" to "SUPERHERO",
    "Supernatural" to "SUPERNATURAL",
    "Thriller" to "THRILLER",
    "Tragedy" to "TRAGEDY",
    "Wuxia" to "WUXIA",
)

val FORMATS = listOf(
    "4-koma" to "FOUR_KOMA",
    "Adaptation" to "ADAPTATION",
    "Anthology" to "ANTHOLOGY",
    "Award Winning" to "AWARD_WINNING",
    "Doujinshi" to "DOUJINSHI",
    "Fan Colored" to "FAN_COLORED",
    "Full Color" to "FULL_COLOR",
    "Long Strip" to "LONG_STRIP",
    "Official Colored" to "OFFICIAL_COLORED",
    "Oneshot" to "ONESHOT",
    "Self Published" to "SELF_PUBLISHED",
    "Web Comic" to "WEB_COMIC",
)

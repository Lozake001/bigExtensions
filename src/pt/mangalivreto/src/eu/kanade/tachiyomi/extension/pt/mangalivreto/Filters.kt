package eu.kanade.tachiyomi.extension.pt.mangalivreto

import eu.kanade.tachiyomi.source.model.Filter
import okhttp3.FormBody

interface FormFilter {
    fun addTo(form: FormBody.Builder)
}

class SortFilter(default: String = "") :
    Filter.Select<String>(
        "Ordenar por",
        SORT_OPTIONS.map { it.first }.toTypedArray(),
        SORT_OPTIONS.indexOfFirst { it.second == default }.coerceAtLeast(0),
    ) {
    val value get() = SORT_OPTIONS[state].second
}

private val SORT_OPTIONS = listOf(
    "Padrão" to "",
    "Mais vistos" to "views",
    "Mais recentes" to "latest",
    "Populares" to "trending",
    "Nota" to "rating",
    "Novos" to "new-manga",
    "A-Z" to "alphabet",
)

private val SORT_META_KEYS = mapOf(
    "views" to "_wp_manga_views",
    "latest" to "_latest_update",
    "trending" to "_wp_manga_week_views_value",
)

fun FormBody.Builder.addOrder(order: String) {
    when (order) {
        "alphabet" -> {
            add("vars[orderby]", "post_title")
            add("vars[order]", "ASC")
        }
        "new-manga" -> {
            add("vars[orderby]", "date")
            add("vars[order]", "DESC")
        }
        "rating" -> {
            add("vars[meta_query][query_avarage_reviews][key]", "_manga_avarage_reviews")
            add("vars[meta_query][query_total_reviews][key]", "_manga_total_votes")
            add("vars[orderby][query_avarage_reviews]", "DESC")
            add("vars[orderby][query_total_reviews]", "DESC")
        }
        else -> SORT_META_KEYS[order]?.let {
            add("vars[orderby]", "meta_value_num")
            add("vars[meta_key]", it)
            add("vars[order]", "DESC")
        }
    }
}

class OptionCheckBox(name: String, val value: String) : Filter.CheckBox(name)

class GenreFilter : Filter.Group<OptionCheckBox>("Gêneros", GENRES.map { OptionCheckBox(it.first, it.second) }) {
    fun addTo(form: FormBody.Builder, operator: String) {
        val selected = state.filter(OptionCheckBox::state).takeIf(List<OptionCheckBox>::isNotEmpty) ?: return

        form.add("vars[tax_query][genre][taxonomy]", "wp-manga-genre")
        form.add("vars[tax_query][genre][field]", "slug")
        selected.forEach { form.add("vars[tax_query][genre][terms][]", it.value) }
        form.add("vars[tax_query][genre][operator]", operator)
    }
}

class GenreModeFilter : Filter.Select<String>("Combinar gêneros", arrayOf("Qualquer um dos selecionados", "Todos os selecionados")) {
    val operator get() = if (state == 1) "AND" else "IN"
}

class StatusFilter :
    Filter.Group<OptionCheckBox>(
        "Status",
        listOf(
            OptionCheckBox("Em andamento", "on-going"),
            OptionCheckBox("Completo", "end"),
            OptionCheckBox("Cancelado", "canceled"),
            OptionCheckBox("Em pausa", "on-hold"),
            OptionCheckBox("Em breve", "upcoming"),
        ),
    ),
    FormFilter {
    override fun addTo(form: FormBody.Builder) {
        val selected = state.filter(OptionCheckBox::state).takeIf(List<OptionCheckBox>::isNotEmpty) ?: return

        form.add("vars[meta_query][status][key]", "_wp_manga_status")
        selected.forEach { form.add("vars[meta_query][status][value][]", it.value) }
        form.add("vars[meta_query][status][compare]", "IN")
    }
}

class AdultFilter :
    Filter.Select<String>("Conteúdo adulto", arrayOf("Todos", "Sem conteúdo adulto", "Somente conteúdo adulto")),
    FormFilter {
    override fun addTo(form: FormBody.Builder) {
        if (state == 0) return

        form.add("vars[meta_query][adult][key]", "manga_adult_content")
        form.add("vars[meta_query][adult][value]", "")
        form.add("vars[meta_query][adult][compare]", if (state == 1) "=" else "!=")
    }
}

open class TaxonomyFilter(name: String, private val key: String, private val taxonomy: String) :
    Filter.Text(name),
    FormFilter {
    override fun addTo(form: FormBody.Builder) {
        val term = state.trim().takeIf(String::isNotEmpty) ?: return

        form.add("vars[tax_query][$key][taxonomy]", taxonomy)
        form.add("vars[tax_query][$key][field]", "name")
        form.add("vars[tax_query][$key][terms]", term)
    }
}

class AuthorFilter : TaxonomyFilter("Autor (nome exato)", "author", "wp-manga-author")

class ArtistFilter : TaxonomyFilter("Artista (nome exato)", "artist", "wp-manga-artist")

class YearFilter : TaxonomyFilter("Ano de lançamento", "release", "wp-manga-release")

private val GENRES = listOf(
    "+18" to "18",
    "Ação" to "acao",
    "Adulto" to "adulto",
    "Artes Marciais" to "artes-marciais",
    "Aventura" to "aventura",
    "Comédia" to "comedia",
    "Demônios" to "demonios",
    "Doujinshi" to "doujinshi",
    "Drama" to "drama",
    "Ecchi" to "ecchi",
    "Escolar" to "escolar",
    "Esportes" to "esportes",
    "Fantasia" to "fantasia",
    "Harem" to "harem",
    "Histórico" to "historico",
    "Isekai" to "isekai",
    "Light Novels" to "light-novels",
    "Mangá" to "manga",
    "Manhuas" to "manhuas",
    "Manhwa" to "manhwa",
    "Psicológico" to "psicologico",
    "Reencarnação" to "reencarnacao",
    "Romance" to "romance",
    "Seinen" to "seinen",
    "Shoujo" to "shoujo",
    "Shounen" to "shounen",
    "Slice of Life" to "slice-of-life",
    "Sobrenatural" to "sobrenatural",
    "Suspense" to "suspense",
    "Tragédia" to "tragedia",
    "Vampiros" to "vampiros",
    "Webtoon" to "webtoon",
    "Yuri" to "yuri",
)

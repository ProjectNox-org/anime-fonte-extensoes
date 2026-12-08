package eu.kanade.tachiyomi.animeextension.pt.anistream

import eu.kanade.tachiyomi.animesource.model.AnimeFilter

internal class SortFilter :
    AnimeFilter.Select<String>(
        "Ordenar por",
        arrayOf("Mais Populares", "Mais Recentes", "Melhor Avaliados", "Título (A-Z)", "Título (Z-A)", "Aleatório"),
    ) {
    val sortBy: String
        get() = arrayOf("CommunityRating", "DateCreated", "CommunityRating", "SortName", "SortName", "Random")[state]

    val sortOrder: String
        get() = if (state == 3) "Ascending" else "Descending"
}

internal class StatusFilter :
    AnimeFilter.Select<String>(
        "Status",
        arrayOf("Todos", "Em exibição", "Finalizado"),
    ) {
    val value: String?
        get() = arrayOf(null, "Continuing", "Ended")[state]
}

internal class YearFilter : AnimeFilter.Select<String>("Ano", arrayOf("Todos") + YEARS) {
    val value: String?
        get() = YEARS.getOrNull(state - 1)
}

internal class GenreCheckBox(name: String) : AnimeFilter.CheckBox(name)

internal class GenreFilter : AnimeFilter.Group<GenreCheckBox>("Gêneros", GENRES.map(::GenreCheckBox)) {
    val values: List<String>
        get() = state.filter { it.state }.map { it.name }
}

private val YEARS = (2026 downTo 2000).map(Int::toString) +
    listOf(
        "1999", "1998", "1997", "1996", "1995", "1994", "1993", "1992", "1991", "1990",
        "1989", "1988", "1987", "1986", "1985", "1983", "1981", "1979", "1971", "1970",
    )

internal val GENRES = listOf(
    "Ação", "Action & Adventure", "Animação", "Aventura", "Cinema TV", "Comédia", "Crime",
    "Documentário", "Drama", "Família", "Fantasia", "Faroeste", "Ficção científica", "Guerra",
    "História", "Kids", "Mistério", "Música", "Romance", "Sci-Fi & Fantasy", "Terror", "Thriller",
    "War & Politics",
)

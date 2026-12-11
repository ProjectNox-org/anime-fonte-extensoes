package eu.kanade.tachiyomi.animeextension.pt.anibunker

import eu.kanade.tachiyomi.animesource.model.AnimeFilter

private val GENRES = arrayOf(
    "Todos", "Ação", "Antropomorfia", "Artes Marciais", "Aventura", "Comédia", "Corrida", "Crime Organizado",
    "Cross-dressing", "Delinquentes", "Demônio", "Detetive", "Drama", "Ecchi", "Educacional", "Erótica", "Espaço",
    "Esporte", "Estratégia", "Fantasia", "Game", "Gore", "Gourmet", "Harém", "Harém Reverso", "Histórico", "Horror",
    "Humor Visual", "Idols", "Isekai", "Josei", "Kodomo", "Magia", "Mahou Shoujo", "Mecha", "Medicina", "Militar",
    "Mistério", "Mitologia", "Musical", "Paródia", "Pets", "Psicológico", "Reencarnação", "Romance", "Samurai",
    "School", "Sci-Fi", "Seinen", "Shoujo", "Shoujo-ai", "Shounen", "Shounen-ai", "Slice of Life", "Sobrenatural",
    "Sobrevivência", "Super Poder", "Suspense", "Terror", "Vampiro", "Vanguarda", "Viagem no Tempo", "Violência",
    "Yaoi",
)

class GenreFilter : AnimeFilter.Select<String>("Gênero", GENRES) {
    val value get() = if (state == 0) "" else GENRES[state]
}

class SectionFilter : AnimeFilter.Select<String>("Seção da página inicial", arrayOf("Nenhuma", "Últimas dublagens")) {
    val isLatestDubs get() = state == 1
}

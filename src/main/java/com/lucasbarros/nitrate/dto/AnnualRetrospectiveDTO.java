package com.lucasbarros.nitrate.dto;

import com.lucasbarros.nitrate.dto.RetrospectiveDTO.Film;
import com.lucasbarros.nitrate.dto.RetrospectiveDTO.RankedItem;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Retrospectiva de um ano do diário: tudo calculado a partir das reviews, nada é salvo. */
public record AnnualRetrospectiveDTO(
        String username,
        String name,
        int year,
        int filmsCount,                         // registros de filmes no ano (reassistidos contam de novo)
        int reviewsCount,                       // reviews com texto
        int likesCount,
        int rewatchCount,                       // filmes reassistidos
        int daysWatched,                        // dias diferentes com algum filme ou série registrado
        Double averageRating,                   // null se nenhum filme teve nota
        Map<String, Integer> ratingDistribution, // "0.5" .. "5.0" -> quantidade
        List<RankedItem> topDirectors,
        List<RankedItem> topGenres,
        List<RankedItem> topActors,             // só atores que aparecem em 3+ filmes do ano
        List<Film> favorites,                   // melhores notas (curtida desempata)
        Film firstFilm,                         // null sem filmes no ano
        Film lastFilm,
        List<MonthCount> months,                // os 12 meses, de janeiro a dezembro
        int seriesCount,                        // séries diferentes registradas no ano
        int seriesEntriesCount,                 // registros de séries (série, temporada ou episódio)
        List<TopSeries> topSeries,              // séries do ano, a primeira é a série do ano
        SeriesStats seriesStats                 // números das séries, à parte dos filmes
) {
    public record MonthCount(String month, int films, int series) {}

    /** `rating` é a maior nota que a série recebeu no ano; `entries`, quantos registros ela teve */
    public record TopSeries(SeriesDTO series, Double rating, boolean liked, int entries) {}

    /**
     * Gêneros e criadores contam séries diferentes, não registros: quem registra episódio por episódio
     * não faz um gênero valer mais do que ele vale.
     */
    public record SeriesStats(
            int episodes,                       // registros de um episódio
            int seasons,                        // registros de uma temporada inteira
            int completeSeries,                 // registros da série inteira
            int reviewsCount,                   // registros com texto
            int likesCount,
            int rewatchCount,
            Double averageRating,               // null se nenhum registro teve nota
            List<RankedItem> topGenres,
            List<RankedItem> topCreators,       // só quem criou 2+ séries do ano
            TopSeries mostWatched,              // a série com mais registros; null sem séries
            BingeDay bingeDay                   // null se nenhum dia teve 3+ registros
    ) {}

    /** o dia com mais registros de série e a série mais registrada nele */
    public record BingeDay(LocalDate date, int entries, SeriesDTO series, int seriesEntries) {}
}

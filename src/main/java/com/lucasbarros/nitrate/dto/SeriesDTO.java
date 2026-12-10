package com.lucasbarros.nitrate.dto;

import com.lucasbarros.nitrate.entities.Series;

import java.time.LocalDate;
import java.util.List;

/** Uma série do Nitrate (o que fica no banco). Detalhes ao vivo do TMDB ficam em SeriesDetailsDTO. */
public record SeriesDTO(
        Long id,
        Long tmdbId,
        String slug,
        String name,
        Integer firstAirYear,
        LocalDate firstAirDate, // data de estreia do primeiro episódio (nula enquanto não há data marcada)
        Integer lastAirYear, // nulo se ainda está no ar
        String status,
        Integer numberOfSeasons,
        Integer numberOfEpisodes,
        Double rating,       // nota do TMDB, de 0 a 10
        String creators,
        List<String> genres,
        String posterPath,
        String overview,
        boolean released) {  // antes da estreia dá para registrar e curtir, mas não dar nota

    public SeriesDTO(Series s) {
        this(s.getId(), s.getTmdbId(), s.getSlug(), s.getName(), s.getFirstAirYear(), s.getFirstAirDate(),
                s.getLastAirYear(), s.getStatus(), s.getNumberOfSeasons(), s.getNumberOfEpisodes(), s.getRating(),
                s.getCreators(), List.copyOf(s.getGenres()), s.getPosterPath(), s.getOverview(), s.jaEstreou());
    }

    /** a mesma série com outro pôster (o escolhido pela pessoa num registro); nulo mantém o da série */
    public SeriesDTO comPoster(String poster) {
        if (poster == null) return this;
        return new SeriesDTO(id, tmdbId, slug, name, firstAirYear, firstAirDate, lastAirYear, status, numberOfSeasons,
                numberOfEpisodes, rating, creators, genres, poster, overview, released);
    }
}

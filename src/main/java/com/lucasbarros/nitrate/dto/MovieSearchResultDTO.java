package com.lucasbarros.nitrate.dto;

import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieSummaryDTO;

// resultado da busca no TMDB. `id` e `slug` só vêm se o filme já foi importado pro nosso banco.
// `alsoKnownAs`: o título pelo qual a busca achou o filme, quando não é o `title` (o original, outra língua)
public class MovieSearchResultDTO {
    private Long id;
    private String slug;
    private Long tmdbId;
    private String title;
    private Integer releaseYear;
    private String posterPath;
    private String overview;
    private Double rating;
    private String alsoKnownAs;

    public MovieSearchResultDTO(TmdbMovieSummaryDTO resumo, Movie local) {
        this(resumo, local, null);
    }

    public MovieSearchResultDTO(TmdbMovieSummaryDTO resumo, Movie local, String alsoKnownAs) {
        this(resumo.getId(), resumo.getTitle(), ano(resumo.getReleaseDate()), resumo.getPosterPath(),
                resumo.getOverview(), resumo.getVoteAverage(), local, alsoKnownAs);
    }

    /** um filme que não veio da busca do TMDB (da filmografia de alguém, da coleção de uma franquia, do banco) */
    public MovieSearchResultDTO(Long tmdbId, String title, Integer releaseYear, String posterPath, String overview,
                                Double rating, Movie local) {
        this(tmdbId, title, releaseYear, posterPath, overview, rating, local, null);
    }

    public MovieSearchResultDTO(Long tmdbId, String title, Integer releaseYear, String posterPath, String overview,
                                Double rating, Movie local, String alsoKnownAs) {
        this.id = local == null ? null : local.getId();
        this.slug = local == null ? null : local.getSlug();
        this.tmdbId = tmdbId;
        this.title = title;
        this.releaseYear = releaseYear;
        this.posterPath = posterPath;
        this.overview = overview;
        this.rating = rating;
        this.alsoKnownAs = alsoKnownAs;
    }

    /** "2014-11-05" → 2014; nulo se a data vier vazia */
    public static Integer ano(String data) {
        return data != null && data.length() >= 4 ? Integer.valueOf(data.substring(0, 4)) : null;
    }

    public Long getId() { return id; }
    public String getSlug() { return slug; }
    public Long getTmdbId() { return tmdbId; }
    public String getTitle() { return title; }
    public Integer getReleaseYear() { return releaseYear; }
    public String getPosterPath() { return posterPath; }
    public String getOverview() { return overview; }
    public Double getRating() { return rating; }
    public String getAlsoKnownAs() { return alsoKnownAs; }
}

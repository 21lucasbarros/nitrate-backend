package com.lucasbarros.nitrate.tmdb.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public class TmdbMovieSummaryDTO {
    private Long id;
    private String title;
    private String overview;

    @JsonProperty("release_date")
    private String releaseDate;

    @JsonProperty("poster_path")
    private String posterPath;

    @JsonProperty("vote_average")
    private Double voteAverage;

    // título na língua original (o `title` vem traduzido para pt-BR)
    @JsonProperty("original_title")
    private String originalTitle;

    @JsonProperty("original_language")
    private String originalLanguage;

    @JsonProperty("vote_count")
    private int voteCount;

    @JsonProperty("backdrop_path")
    private String backdropPath;

    private Double popularity;

    private boolean adult;

    @JsonProperty("genre_ids")
    private List<Integer> genreIds = new ArrayList<>();

    // os títulos em outras línguas (TitulosAlternativos), quando a busca precisou deles; não vêm do TMDB
    @JsonIgnore
    private List<String> outrosTitulos = List.of();

    public String getOriginalTitle() { return originalTitle; }
    public void setOriginalTitle(String originalTitle) { this.originalTitle = originalTitle; }
    public String getOriginalLanguage() { return originalLanguage; }
    public void setOriginalLanguage(String originalLanguage) { this.originalLanguage = originalLanguage; }
    @JsonIgnore
    public List<String> getOutrosTitulos() { return outrosTitulos; }
    public void setOutrosTitulos(List<String> outrosTitulos) { this.outrosTitulos = outrosTitulos == null ? List.of() : outrosTitulos; }

    /** todos os títulos conhecidos: o traduzido, o original e os de outras línguas */
    public List<String> titulos() {
        List<String> titulos = new ArrayList<>(Arrays.asList(title, originalTitle));
        titulos.addAll(outrosTitulos);
        return titulos;
    }
    public int getVoteCount() { return voteCount; }
    public void setVoteCount(int voteCount) { this.voteCount = voteCount; }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getOverview() { return overview; }
    public void setOverview(String overview) { this.overview = overview; }
    public String getReleaseDate() { return releaseDate; }
    public void setReleaseDate(String releaseDate) { this.releaseDate = releaseDate; }
    public String getPosterPath() { return posterPath; }
    public void setPosterPath(String posterPath) { this.posterPath = posterPath; }
    public Double getVoteAverage() { return voteAverage; }
    public void setVoteAverage(Double voteAverage) { this.voteAverage = voteAverage; }
    public String getBackdropPath() { return backdropPath; }
    public void setBackdropPath(String backdropPath) { this.backdropPath = backdropPath; }
    public Double getPopularity() { return popularity; }
    public void setPopularity(Double popularity) { this.popularity = popularity; }
    public boolean isAdult() { return adult; }
    public void setAdult(boolean adult) { this.adult = adult; }
    public List<Integer> getGenreIds() { return genreIds; }
    public void setGenreIds(List<Integer> genreIds) { this.genreIds = genreIds == null ? new ArrayList<>() : genreIds; }
}

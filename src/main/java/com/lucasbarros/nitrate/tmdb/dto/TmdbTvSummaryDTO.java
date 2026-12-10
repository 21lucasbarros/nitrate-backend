package com.lucasbarros.nitrate.tmdb.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** uma série nos resultados de busca e nas listas do TMDB (/search/tv, /trending/tv...) */
@JsonIgnoreProperties(ignoreUnknown = true)
public class TmdbTvSummaryDTO {
    private Long id;
    private String name;
    private String overview;

    @JsonProperty("first_air_date")
    private String firstAirDate;

    @JsonProperty("poster_path")
    private String posterPath;

    @JsonProperty("vote_average")
    private Double voteAverage;

    @JsonProperty("vote_count")
    private int voteCount;

    // nome na língua original (o `name` vem traduzido para pt-BR)
    @JsonProperty("original_name")
    private String originalName;

    @JsonProperty("original_language")
    private String originalLanguage;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getOverview() { return overview; }
    public void setOverview(String overview) { this.overview = overview; }
    public String getFirstAirDate() { return firstAirDate; }
    public void setFirstAirDate(String firstAirDate) { this.firstAirDate = firstAirDate; }
    public String getPosterPath() { return posterPath; }
    public void setPosterPath(String posterPath) { this.posterPath = posterPath; }
    public Double getVoteAverage() { return voteAverage; }
    public void setVoteAverage(Double voteAverage) { this.voteAverage = voteAverage; }
    public int getVoteCount() { return voteCount; }
    public void setVoteCount(int voteCount) { this.voteCount = voteCount; }
    public String getOriginalName() { return originalName; }
    public void setOriginalName(String originalName) { this.originalName = originalName; }
    public String getOriginalLanguage() { return originalLanguage; }
    public void setOriginalLanguage(String originalLanguage) { this.originalLanguage = originalLanguage; }

    // gêneros de TV do TMDB (ex.: 10764 = Reality), para separar séries de programas
    @JsonProperty("genre_ids")
    private List<Integer> genreIds = new ArrayList<>();

    public List<Integer> getGenreIds() { return genreIds; }
    public void setGenreIds(List<Integer> genreIds) { this.genreIds = genreIds == null ? new ArrayList<>() : genreIds; }

    // os nomes em outras línguas (TitulosAlternativos), quando a busca precisou deles; não vêm do TMDB
    @JsonIgnore
    private List<String> outrosTitulos = List.of();

    @JsonIgnore
    public List<String> getOutrosTitulos() { return outrosTitulos; }
    public void setOutrosTitulos(List<String> outrosTitulos) { this.outrosTitulos = outrosTitulos == null ? List.of() : outrosTitulos; }

    /** todos os nomes conhecidos: o traduzido, o original e os de outras línguas */
    public List<String> titulos() {
        List<String> titulos = new ArrayList<>(Arrays.asList(name, originalName));
        titulos.addAll(outrosTitulos);
        return titulos;
    }
}

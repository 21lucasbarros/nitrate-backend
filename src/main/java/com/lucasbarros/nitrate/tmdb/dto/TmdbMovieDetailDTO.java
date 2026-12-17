package com.lucasbarros.nitrate.tmdb.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public class TmdbMovieDetailDTO {
    private Long id;

    // conteúdo adulto: não é importado (TmdbImportService e SeriesService)
    private boolean adult;
    private String title;

    // título e língua originais: sem tradução em pt-BR, o TMDB repete o original no `title`
    @JsonProperty("original_title")
    private String originalTitle;

    @JsonProperty("original_language")
    private String originalLanguage;
    private String overview;

    @JsonProperty("release_date")
    private String releaseDate;

    @JsonProperty("vote_average")
    private double voteAverage;

    @JsonProperty("vote_count")
    private Integer voteCount;

    private Double popularity;

    @JsonProperty("poster_path")
    private String posterPath;

    @JsonProperty("backdrop_path")
    private String backdropPath;

    private String tagline;

    private Integer runtime; // minutos; 0 ou nulo quando o TMDB ainda não sabe

    private List<TmdbGenreDTO> genres = new ArrayList<>();

    @JsonProperty("belongs_to_collection")
    private TmdbCollectionDTO belongsToCollection;

    private TmdbCreditsDTO credits;

    private TmdbKeywordsResponseDTO keywords;

    private TmdbMovieImagesDTO images; // só com append_to_response=images

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getOriginalTitle() { return originalTitle; }
    public void setOriginalTitle(String originalTitle) { this.originalTitle = originalTitle; }
    public String getOriginalLanguage() { return originalLanguage; }
    public void setOriginalLanguage(String originalLanguage) { this.originalLanguage = originalLanguage; }
    public String getOverview() { return overview; }
    public void setOverview(String overview) { this.overview = overview; }
    public String getReleaseDate() { return releaseDate; }
    public void setReleaseDate(String releaseDate) { this.releaseDate = releaseDate; }
    public Double getVoteAverage() { return voteAverage; }

    public int getVoteCount() { return voteCount == null ? 0 : voteCount; }
    public void setVoteAverage(Double voteAverage) { this.voteAverage = voteAverage; }
    public Double getPopularity() { return popularity; }
    public void setPopularity(Double popularity) { this.popularity = popularity; }
    public TmdbKeywordsResponseDTO getKeywords() { return keywords; }
    public void setKeywords(TmdbKeywordsResponseDTO keywords) { this.keywords = keywords; }
    public String getPosterPath() { return posterPath; }
    public void setPosterPath(String posterPath) { this.posterPath = posterPath; }
    public String getBackdropPath() { return backdropPath; }
    public void setBackdropPath(String backdropPath) { this.backdropPath = backdropPath; }
    public String getTagline() { return tagline; }
    public void setTagline(String tagline) { this.tagline = tagline; }
    public Integer getRuntime() { return runtime; }
    public void setRuntime(Integer runtime) { this.runtime = runtime; }
    public List<TmdbGenreDTO> getGenres() { return genres; }
    public void setGenres(List<TmdbGenreDTO> genres) { this.genres = genres; }
    public TmdbCollectionDTO getBelongsToCollection() { return belongsToCollection; }
    public void setBelongsToCollection(TmdbCollectionDTO belongsToCollection) { this.belongsToCollection = belongsToCollection; }
    public TmdbCreditsDTO getCredits() { return credits; }
    public void setCredits(TmdbCreditsDTO credits) { this.credits = credits; }
    public TmdbMovieImagesDTO getImages() { return images; }
    public void setImages(TmdbMovieImagesDTO images) { this.images = images; }

    public boolean isAdult() { return adult; }
    public void setAdult(boolean adult) { this.adult = adult; }
}

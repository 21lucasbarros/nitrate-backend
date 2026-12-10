package com.lucasbarros.nitrate.tmdb.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;

// uma coleção do TMDB (/collection/{id}): a saga e todos os filmes dela, inclusive os anunciados
@JsonIgnoreProperties(ignoreUnknown = true)
public class TmdbCollectionDetailDTO {
    private Long id;
    private String name;
    private String overview;

    @JsonProperty("poster_path")
    private String posterPath;

    @JsonProperty("backdrop_path")
    private String backdropPath;

    private List<Part> parts = new ArrayList<>();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getOverview() { return overview; }
    public void setOverview(String overview) { this.overview = overview; }
    public String getPosterPath() { return posterPath; }
    public void setPosterPath(String posterPath) { this.posterPath = posterPath; }
    public String getBackdropPath() { return backdropPath; }
    public void setBackdropPath(String backdropPath) { this.backdropPath = backdropPath; }
    public List<Part> getParts() { return parts; }
    public void setParts(List<Part> parts) { this.parts = parts == null ? new ArrayList<>() : parts; }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Part {
        private Long id;
        private String title;
        private boolean adult;

        @JsonProperty("original_title")
        private String originalTitle;

        @JsonProperty("original_language")
        private String originalLanguage;

        @JsonProperty("release_date")
        private String releaseDate;

        @JsonProperty("poster_path")
        private String posterPath;

        @JsonProperty("backdrop_path")
        private String backdropPath;

        @JsonProperty("vote_average")
        private Double voteAverage;

        @JsonProperty("vote_count")
        private Integer voteCount;

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public String getOriginalTitle() { return originalTitle; }
        public void setOriginalTitle(String originalTitle) { this.originalTitle = originalTitle; }
        public String getOriginalLanguage() { return originalLanguage; }
        public void setOriginalLanguage(String originalLanguage) { this.originalLanguage = originalLanguage; }
        public boolean isAdult() { return adult; }
        public void setAdult(boolean adult) { this.adult = adult; }
        /** "2019-06-19"; nulo quando o filme ainda não tem estreia marcada */
        public String getReleaseDate() { return releaseDate == null || releaseDate.isEmpty() ? null : releaseDate; }
        public void setReleaseDate(String releaseDate) { this.releaseDate = releaseDate; }
        public String getPosterPath() { return posterPath; }
        public void setPosterPath(String posterPath) { this.posterPath = posterPath; }
        public String getBackdropPath() { return backdropPath; }
        public void setBackdropPath(String backdropPath) { this.backdropPath = backdropPath; }
        public Double getVoteAverage() { return voteAverage; }
        public void setVoteAverage(Double voteAverage) { this.voteAverage = voteAverage; }
        public int getVoteCount() { return voteCount == null ? 0 : voteCount; }
        public void setVoteCount(Integer voteCount) { this.voteCount = voteCount; }
    }
}

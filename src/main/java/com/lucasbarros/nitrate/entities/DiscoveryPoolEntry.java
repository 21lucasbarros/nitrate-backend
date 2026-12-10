package com.lucasbarros.nitrate.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

/**
 * Candidato persistido no pool curado da seção "Descubra algo novo".
 * Atualizado periodicamente em segundo plano pelo DiscoveryService.
 */
@Entity
@Table(name = "tb_discovery_pool")
public class DiscoveryPoolEntry {

    @Id
    @Column(name = "tmdb_id")
    private Long tmdbId;

    @Column(nullable = false)
    private String title;

    @Column(name = "release_year")
    private Integer releaseYear;

    @Column(name = "release_date")
    private LocalDate releaseDate;

    @Column(name = "poster_path")
    private String posterPath;

    @Column(name = "backdrop_path")
    private String backdropPath;

    @Column(length = 1000)
    private String overview;

    @Column(name = "original_language", length = 16)
    private String originalLanguage;

    private String director;

    @Column(length = 500)
    private String genres;

    @Column(name = "tmdb_rating")
    private Double tmdbRating;

    @Column(name = "vote_count", nullable = false)
    private int voteCount;

    @Column(nullable = false)
    private double popularity;

    @Column(name = "rt_critics")
    private Integer rtCritics;

    @Column(name = "rt_critics_state", length = 32)
    private String rtCriticsState;

    @Column(name = "rt_audience")
    private Integer rtAudience;

    @Column(name = "rt_audience_state", length = 32)
    private String rtAudienceState;

    @Column(name = "rt_url", length = 500)
    private String rtUrl;

    @Column(name = "nitrate_rating")
    private Double nitrateRating;

    @Column(name = "nitrate_recent_count", nullable = false)
    private int nitrateRecentCount;

    @Column(name = "in_official_list", nullable = false)
    private boolean inOfficialList;

    @Column(name = "in_theaters_br", nullable = false)
    private boolean inTheatersBr;

    @Column(name = "trending_tmdb", nullable = false)
    private boolean trendingTmdb;

    @Column(name = "trending_trakt", nullable = false)
    private boolean trendingTrakt;

    @Column(nullable = false, length = 32)
    private String category;

    @Column(nullable = false, length = 120)
    private String reason;

    @Column(name = "discovery_score", nullable = false)
    private double discoveryScore;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public DiscoveryPoolEntry() {
    }

    public List<String> genreList() {
        if (genres == null || genres.isBlank()) return List.of();
        return Arrays.stream(genres.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    public void setGenreList(List<String> list) {
        if (list == null || list.isEmpty()) {
            this.genres = null;
        } else {
            String joined = String.join(",", list);
            this.genres = joined.length() > 500 ? joined.substring(0, 500) : joined;
        }
    }

    public Long getTmdbId() { return tmdbId; }
    public void setTmdbId(Long tmdbId) { this.tmdbId = tmdbId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public Integer getReleaseYear() { return releaseYear; }
    public void setReleaseYear(Integer releaseYear) { this.releaseYear = releaseYear; }
    public LocalDate getReleaseDate() { return releaseDate; }
    public void setReleaseDate(LocalDate releaseDate) { this.releaseDate = releaseDate; }
    public String getPosterPath() { return posterPath; }
    public void setPosterPath(String posterPath) { this.posterPath = posterPath; }
    public String getBackdropPath() { return backdropPath; }
    public void setBackdropPath(String backdropPath) { this.backdropPath = backdropPath; }
    public String getOverview() { return overview; }
    public void setOverview(String overview) { this.overview = overview; }
    public String getOriginalLanguage() { return originalLanguage; }
    public void setOriginalLanguage(String originalLanguage) { this.originalLanguage = originalLanguage; }
    public String getDirector() { return director; }
    public void setDirector(String director) { this.director = director; }
    public String getGenres() { return genres; }
    public void setGenres(String genres) { this.genres = genres; }
    public Double getTmdbRating() { return tmdbRating; }
    public void setTmdbRating(Double tmdbRating) { this.tmdbRating = tmdbRating; }
    public int getVoteCount() { return voteCount; }
    public void setVoteCount(int voteCount) { this.voteCount = voteCount; }
    public double getPopularity() { return popularity; }
    public void setPopularity(double popularity) { this.popularity = popularity; }
    public Integer getRtCritics() { return rtCritics; }
    public void setRtCritics(Integer rtCritics) { this.rtCritics = rtCritics; }
    public String getRtCriticsState() { return rtCriticsState; }
    public void setRtCriticsState(String rtCriticsState) { this.rtCriticsState = rtCriticsState; }
    public Integer getRtAudience() { return rtAudience; }
    public void setRtAudience(Integer rtAudience) { this.rtAudience = rtAudience; }
    public String getRtAudienceState() { return rtAudienceState; }
    public void setRtAudienceState(String rtAudienceState) { this.rtAudienceState = rtAudienceState; }
    public String getRtUrl() { return rtUrl; }
    public void setRtUrl(String rtUrl) { this.rtUrl = rtUrl; }
    public Double getNitrateRating() { return nitrateRating; }
    public void setNitrateRating(Double nitrateRating) { this.nitrateRating = nitrateRating; }
    public int getNitrateRecentCount() { return nitrateRecentCount; }
    public void setNitrateRecentCount(int nitrateRecentCount) { this.nitrateRecentCount = nitrateRecentCount; }
    public boolean isInOfficialList() { return inOfficialList; }
    public void setInOfficialList(boolean inOfficialList) { this.inOfficialList = inOfficialList; }
    public boolean isInTheatersBr() { return inTheatersBr; }
    public void setInTheatersBr(boolean inTheatersBr) { this.inTheatersBr = inTheatersBr; }
    public boolean isTrendingTmdb() { return trendingTmdb; }
    public void setTrendingTmdb(boolean trendingTmdb) { this.trendingTmdb = trendingTmdb; }
    public boolean isTrendingTrakt() { return trendingTrakt; }
    public void setTrendingTrakt(boolean trendingTrakt) { this.trendingTrakt = trendingTrakt; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public double getDiscoveryScore() { return discoveryScore; }
    public void setDiscoveryScore(double discoveryScore) { this.discoveryScore = discoveryScore; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}

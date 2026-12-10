package com.lucasbarros.nitrate.trakt.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Item das listas públicas da Trakt (/movies/trending e /movies/watched/weekly).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class TraktMovieListItemDTO {
    private Integer watchers;

    @JsonProperty("watcher_count")
    private Integer watcherCount;

    @JsonProperty("play_count")
    private Integer playCount;

    private Movie movie;

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Movie {
        private String title;
        private Integer year;
        private TraktSearchResultDTO.Ids ids;

        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public Integer getYear() { return year; }
        public void setYear(Integer year) { this.year = year; }
        public TraktSearchResultDTO.Ids getIds() { return ids; }
        public void setIds(TraktSearchResultDTO.Ids ids) { this.ids = ids; }
    }

    public Long tmdbId() {
        return movie != null && movie.ids != null ? movie.ids.getTmdb() : null;
    }

    public int audiencia() {
        if (watchers != null) return watchers;
        if (watcherCount != null) return watcherCount;
        return playCount != null ? playCount : 0;
    }

    public Integer getWatchers() { return watchers; }
    public void setWatchers(Integer watchers) { this.watchers = watchers; }
    public Integer getWatcherCount() { return watcherCount; }
    public void setWatcherCount(Integer watcherCount) { this.watcherCount = watcherCount; }
    public Integer getPlayCount() { return playCount; }
    public void setPlayCount(Integer playCount) { this.playCount = playCount; }
    public Movie getMovie() { return movie; }
    public void setMovie(Movie movie) { this.movie = movie; }
}

package com.lucasbarros.nitrate.trakt.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Um resultado de GET /search/tmdb/{id}: o filme ou a série com os ids nas outras bases */
@JsonIgnoreProperties(ignoreUnknown = true)
public class TraktSearchResultDTO {
    private Item movie; // type=movie
    private Item show;  // type=show

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Item {
        private Ids ids;

        public Ids getIds() { return ids; }
        public void setIds(Ids ids) { this.ids = ids; }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Ids {
        private Long trakt;
        private Long tmdb;

        public Long getTrakt() { return trakt; }
        public void setTrakt(Long trakt) { this.trakt = trakt; }
        public Long getTmdb() { return tmdb; }
        public void setTmdb(Long tmdb) { this.tmdb = tmdb; }
    }

    /** o item do resultado, seja filme ou série */
    public Item item() {
        return movie != null ? movie : show;
    }

    public Item getMovie() { return movie; }
    public void setMovie(Item movie) { this.movie = movie; }
    public Item getShow() { return show; }
    public void setShow(Item show) { this.show = show; }
}

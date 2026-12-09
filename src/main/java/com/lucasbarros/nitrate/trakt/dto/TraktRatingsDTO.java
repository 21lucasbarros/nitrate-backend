package com.lucasbarros.nitrate.trakt.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * GET /movies/{id}/ratings?extended=all (ou /shows): a Trakt junta as notas de outras bases.
 * Daqui só interessa o Rotten Tomatoes; o resto (IMDb, Letterboxd, Metacritic) fica de fora.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class TraktRatingsDTO {

    @JsonProperty("rotten_tomatoes")
    private RottenTomatoes rottenTomatoes;

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class RottenTomatoes {
        private Integer rating;      // Tomatometer (críticos), 0 a 100
        private String state;        // "fresh" ou "rotten"

        @JsonProperty("user_rating")
        private Integer userRating;  // Popcornmeter (público), 0 a 100

        @JsonProperty("user_state")
        private String userState;    // "upright" ou "spilled"

        private String link;

        public Integer getRating() { return rating; }
        public void setRating(Integer rating) { this.rating = rating; }
        public String getState() { return state; }
        public void setState(String state) { this.state = state; }
        public Integer getUserRating() { return userRating; }
        public void setUserRating(Integer userRating) { this.userRating = userRating; }
        public String getUserState() { return userState; }
        public void setUserState(String userState) { this.userState = userState; }
        public String getLink() { return link; }
        public void setLink(String link) { this.link = link; }
    }

    public RottenTomatoes getRottenTomatoes() { return rottenTomatoes; }
    public void setRottenTomatoes(RottenTomatoes rottenTomatoes) { this.rottenTomatoes = rottenTomatoes; }
}

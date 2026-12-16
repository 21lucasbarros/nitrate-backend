package com.lucasbarros.nitrate.tmdb.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public class TmdbKeywordsResponseDTO {
    private List<TmdbKeywordDTO> keywords = new ArrayList<>();

    public List<TmdbKeywordDTO> getKeywords() { return keywords; }
    public void setKeywords(List<TmdbKeywordDTO> keywords) { this.keywords = keywords; }
}

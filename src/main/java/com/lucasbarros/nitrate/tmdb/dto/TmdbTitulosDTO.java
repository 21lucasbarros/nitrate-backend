package com.lucasbarros.nitrate.tmdb.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Os títulos de um filme ou série em todas as línguas: os detalhes com alternative_titles e
 * translations. Filme usa title/original_title e alternative_titles.titles; série, name/original_name
 * e alternative_titles.results.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TmdbTitulosDTO(
        String title,
        String name,
        @JsonProperty("original_title") String originalTitle,
        @JsonProperty("original_name") String originalName,
        @JsonProperty("alternative_titles") Alternativos alternativos,
        @JsonProperty("translations") Traducoes traducoes) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Alternativos(List<Titulo> titles, List<Titulo> results) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Titulo(String title) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Traducoes(List<Traducao> translations) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Traducao(Dados data) {}

    // a tradução sem título próprio vem com o campo vazio
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Dados(String title, String name) {}

    /** todos os títulos, o original primeiro, com repetidos e vazios (quem usa limpa) */
    public List<String> todos() {
        List<String> todos = new ArrayList<>(List.of(
                originalTitle == null ? "" : originalTitle, originalName == null ? "" : originalName,
                title == null ? "" : title, name == null ? "" : name));
        if (traducoes != null && traducoes.translations() != null) {
            for (Traducao traducao : traducoes.translations()) {
                if (traducao == null || traducao.data() == null) continue;
                if (traducao.data().title() != null) todos.add(traducao.data().title());
                if (traducao.data().name() != null) todos.add(traducao.data().name());
            }
        }
        if (alternativos != null) {
            for (List<Titulo> lista : Arrays.asList(alternativos.titles(), alternativos.results())) {
                if (lista == null) continue;
                for (Titulo titulo : lista) {
                    if (titulo != null && titulo.title() != null) todos.add(titulo.title());
                }
            }
        }
        return todos;
    }
}

package com.lucasbarros.nitrate.dto;

import java.util.List;

/**
 * A busca global (GET /search): os resultados agrupados por tipo, os grupos e os itens de cada um do
 * mais para o menos relevante. Tipos sem resultado não aparecem.
 *
 * O `item` de cada resultado é o DTO que o tipo já tem nas outras buscas: MovieSearchResultDTO,
 * SeriesSearchResultDTO, PersonSummaryDTO, FranchiseSummaryDTO ou GenreSearchResultDTO.
 */
public record GlobalSearchDTO(String query, List<Group> groups) {

    public enum Type { FRANCHISE, MOVIE, SERIES, PERSON, GENRE }

    /** `relevance`: a do melhor resultado do grupo */
    public record Group(Type type, double relevance, List<Hit> results) {}

    /**
     * `relevance` de 0 a 1. `related` só vem quando o resultado entrou pela ligação com outro (o filme
     * de uma pessoa, o filme ou a série de uma franquia, a franquia de um filme), e não pelo nome.
     */
    public record Hit(double relevance, Related related, Object item) {}

    /**
     * De onde veio um resultado relacionado: `kind` DIRECTOR ou ACTOR (filmes de uma pessoa), FRANCHISE
     * (filmes e séries de uma franquia) ou MOVIE (a franquia de um filme); `name` é o nome de quem o trouxe.
     */
    public record Related(String kind, String name) {}
}

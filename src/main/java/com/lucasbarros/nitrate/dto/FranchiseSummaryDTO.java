package com.lucasbarros.nitrate.dto;

/**
 * uma franquia nos resultados da busca; `films` e os pôsteres saem da coleção do TMDB (nulos se ela
 * falhar). `type`: UNIVERSO, FRANQUIA ou SAGA nas do catálogo, nulo nas outras
 */
public record FranchiseSummaryDTO(String slug, String name, String posterPath, String backdropPath, Integer films,
                                  Integer firstYear, Integer lastYear, String type) {
}

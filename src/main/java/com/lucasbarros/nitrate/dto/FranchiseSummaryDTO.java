package com.lucasbarros.nitrate.dto;

/** uma franquia nos resultados da busca; `films` e os pôsteres saem da coleção do TMDB (nulos se ela falhar) */
public record FranchiseSummaryDTO(String slug, String name, String posterPath, String backdropPath, Integer films,
                                  Integer firstYear, Integer lastYear) {
}

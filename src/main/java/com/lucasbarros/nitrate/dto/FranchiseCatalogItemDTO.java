package com.lucasbarros.nitrate.dto;

import java.util.List;

/**
 * Uma franquia na página do catálogo (GET /franchises). `parents`: os endereços das franquias de
 * que ela é parte (a saga de Nolan é parte de Batman; Homem-Aranha (MCU), de Homem-Aranha e do MCU).
 * `aliases`: os outros nomes que a busca aceita ("Thor" → MCU). `films`, os anos e os pôsteres saem
 * dos filmes (nulos se o TMDB falhar).
 */
public record FranchiseCatalogItemDTO(String slug, String name, String originalName, List<String> aliases, String type,
                                      String source, String category, String studio, List<String> genres, List<String> parents,
                                      String posterPath, String backdropPath, Integer films, Integer firstYear,
                                      Integer lastYear) {
}

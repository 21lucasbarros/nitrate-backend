package com.lucasbarros.nitrate.dto;

/** um gênero na busca, com quantos filmes e séries do Nitrate o têm (o link abre o catálogo filtrado) */
public record GenreSearchResultDTO(String name, long movies, long series) {
}

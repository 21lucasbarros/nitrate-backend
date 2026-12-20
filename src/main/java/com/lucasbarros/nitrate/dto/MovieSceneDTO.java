package com.lucasbarros.nitrate.dto;

/** GET /movies/tmdb/{tmdbId}/scene: a cena para o fundo automático (o topo da página de uma pessoa); null sem nenhuma */
public record MovieSceneDTO(Long tmdbId, String path) {
}

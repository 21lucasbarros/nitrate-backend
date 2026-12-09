package com.lucasbarros.nitrate.dto;

/**
 * As notas do Rotten Tomatoes de um filme ou série (via Trakt). Tudo nulo quando o título não tem
 * nota lá, a Trakt não respondeu ou a integração está desligada: a página simplesmente não mostra.
 */
public record RottenTomatoesDTO(
        Integer critics,       // Tomatometer, 0 a 100
        String criticsState,   // "fresh" ou "rotten"
        Integer audience,      // Popcornmeter, 0 a 100
        String audienceState,  // "upright" ou "spilled"
        String url             // a página do título no Rotten Tomatoes
) {
    public static RottenTomatoesDTO vazio() {
        return new RottenTomatoesDTO(null, null, null, null, null);
    }
}

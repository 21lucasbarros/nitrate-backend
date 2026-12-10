package com.lucasbarros.nitrate.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * Um filme da curadoria "Descubra algo novo", com os metadados editoriais e sinais de recepção.
 */
public record DiscoveryItemDTO(
        Long id,
        String slug,
        Long tmdbId,
        String title,
        Integer releaseYear,
        LocalDate releaseDate,
        String posterPath,
        String backdropPath,
        String overview,
        String director,
        String originalLanguage,
        String originLabel,
        List<String> genres,
        Double tmdbRating,
        RottenTomatoesDTO rottenTomatoes,
        Double nitrateRating,
        String category,
        String badge,
        String reason
) {}

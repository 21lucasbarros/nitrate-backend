package com.lucasbarros.nitrate.dto;

import java.time.Instant;
import java.util.List;

/**
 * Resposta de GET /movies/discover: um destaque editorial + grade curada + metadados para renovação.
 */
public record DiscoveryResponseDTO(
        DiscoveryItemDTO featured,
        List<DiscoveryItemDTO> items,
        String tab,
        int totalAvailable,
        Instant updatedAt
) {}

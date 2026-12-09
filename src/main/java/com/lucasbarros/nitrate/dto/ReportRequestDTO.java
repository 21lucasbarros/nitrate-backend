package com.lucasbarros.nitrate.dto;

/**
 * Denúncia: `type` é USER, REVIEW, SERIES_REVIEW, REVIEW_COMMENT, SERIES_REVIEW_COMMENT, LIST ou
 * LIST_COMMENT. No perfil vai o `username`; no resto, o `targetId` (id da review, lista ou
 * comentário). `reason`: SPAM, HARASSMENT, HATE, SEXUAL, VIOLENCE, SPOILER ou OTHER.
 */
public record ReportRequestDTO(String type, Long targetId, String username, String reason, String details) {
}

package com.lucasbarros.nitrate.dto;

/** PUT /admin/users/{username}/achievements/{type}: o assunto (slug/id do TMDB ou @ do Nitrate) */
public record AchievementAwardDTO(String subject) {
}

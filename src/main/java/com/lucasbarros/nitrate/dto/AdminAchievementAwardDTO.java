package com.lucasbarros.nitrate.dto;

/** uma conquista concedida, com quem recebeu (lista de conquistas do painel) */
public record AdminAchievementAwardDTO(UserSummaryDTO user, AchievementDTO achievement) {
}

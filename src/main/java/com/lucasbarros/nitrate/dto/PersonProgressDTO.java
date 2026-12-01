package com.lucasbarros.nitrate.dto;

import java.util.Set;

/**
 * Quanto da filmografia de uma pessoa você já viu: `watched` de `total` filmes já lançados.
 * `achievement` existe quando a filmografia completa virou conquista (pode ser de antes de a
 * pessoa lançar filmes novos, então nem sempre `watched == total`).
 * `watchedTmdbIds` e `watchedSeriesTmdbIds` dizem quais filmes e séries dela você registrou, para
 * a página marcar os pôsteres (os filmes podem incluir um que ainda não estreou, visto em festival).
 */
public record PersonProgressDTO(int watched, int total, AchievementDTO achievement,
                                Set<Long> watchedTmdbIds, Set<Long> watchedSeriesTmdbIds) {
}

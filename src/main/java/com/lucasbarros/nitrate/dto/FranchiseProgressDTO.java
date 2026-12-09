package com.lucasbarros.nitrate.dto;

import java.util.List;
import java.util.Set;

/**
 * Quanto da franquia você já viu: `watched` de `total` filmes já lançados. `achievement` existe
 * quando a franquia completa virou conquista (pode ser de antes de um filme novo, então nem sempre
 * `watched == total`). `secretAchievement`: a relíquia secreta da franquia, só depois de
 * conquistada (antes disso nem se sabe que existe). `watchedTmdbIds` marca os pôsteres, inclusive
 * de um filme visto antes da estreia; `watchedSeriesTmdbIds`, as séries, que não entram no
 * progresso nem na conquista. `eraAchievements`: as eras completas (007 de cada ator), nas
 * franquias que têm eras. `parts`: o progresso e a relíquia de cada parte (Homem de Ferro no MCU),
 * que não depende de completar a franquia toda.
 */
public record FranchiseProgressDTO(int watched, int total, AchievementDTO achievement, AchievementDTO secretAchievement,
                                   List<AchievementDTO> eraAchievements, Set<Long> watchedTmdbIds,
                                   Set<Long> watchedSeriesTmdbIds, List<Part> parts) {

    /** uma parte da franquia, pelo endereço dela (o mesmo de FranchiseDTO.Part) */
    public record Part(String slug, int watched, int total, AchievementDTO achievement) {}
}

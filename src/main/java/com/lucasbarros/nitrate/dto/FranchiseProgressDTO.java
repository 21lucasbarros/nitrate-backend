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
 * franquias que têm eras. `parts`: o progresso e a conquista de cada parte (Homem de Ferro no MCU),
 * que não depende de completar a franquia toda; no universo, também os outros capítulos dele
 * (Homem-Aranha (MCU), Hulk), com `chapter` true. `chapterOf`: o universo de que esta franquia é
 * capítulo, quando a conquista dela já foi concedida como capítulo.
 */
public record FranchiseProgressDTO(int watched, int total, AchievementDTO achievement, AchievementDTO secretAchievement,
                                   List<AchievementDTO> eraAchievements, Set<Long> watchedTmdbIds,
                                   Set<Long> watchedSeriesTmdbIds, List<Part> parts, Universe chapterOf) {

    /**
     * uma parte da franquia, pelo endereço dela (o mesmo de FranchiseDTO.Part), ou um capítulo do universo;
     * `chapter`: não vale relíquia própria (capítulo do universo)
     */
    public record Part(String slug, int watched, int total, AchievementDTO achievement, String name, boolean chapter) {}

    /** o universo pelo endereço e pelo nome */
    public record Universe(String slug, String name) {}
}

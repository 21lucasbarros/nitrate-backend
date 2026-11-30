package com.lucasbarros.nitrate.dto;

import com.lucasbarros.nitrate.entities.UserAchievement;

import java.time.Instant;

/** conquista no perfil; `hidden` só aparece como true para a dona (visitantes nem recebem as ocultas) */
public record AchievementDTO(Long id, String type, Person person, int films, boolean hidden, Instant achievedAt) {

    /**
     * `slug` nulo: o link usa o id. `username` preenchido: o assunto é uma conta do Nitrate (não
     * uma pessoa do TMDB), e `avatar` traz a foto dela; `tmdbId` fica nulo nesse caso.
     */
    public record Person(Long tmdbId, String name, String profilePath, String slug, String username, String avatar) {}

    public AchievementDTO(UserAchievement a, String slug) {
        this(a.getId(), a.getType(),
                new Person(a.getSubjectUsername() == null ? a.getPersonTmdbId() : null,
                        a.getPersonName(), a.getPersonProfilePath(), slug,
                        a.getSubjectUsername(), a.getSubjectAvatar()),
                a.getFilms(), a.isHidden(), a.getAchievedAt());
    }
}

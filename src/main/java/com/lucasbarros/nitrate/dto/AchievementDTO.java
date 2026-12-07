package com.lucasbarros.nitrate.dto;

import com.lucasbarros.nitrate.entities.UserAchievement;

import java.time.Instant;

/**
 * conquista no perfil; `hidden` só aparece como true para a dona (visitantes nem recebem as ocultas).
 * `rarity`: nas relíquias, a porcentagem das contas do Nitrate que têm a mesma; nula nas outras.
 * `franchiseTmdbId`: nas relíquias, a coleção do TMDB da franquia (na de era, o assunto é o ator).
 */
public record AchievementDTO(Long id, String type, Person person, int films, boolean hidden, Instant achievedAt,
                             Double rarity, Long franchiseTmdbId) {

    /**
     * `slug` nulo: o link usa o id. `username` preenchido: o assunto é uma conta do Nitrate (não
     * uma pessoa do TMDB), e `avatar` traz a foto dela; `tmdbId` fica nulo nesse caso. Nas
     * relíquias, `slug` é o endereço da franquia.
     */
    public record Person(Long tmdbId, String name, String profilePath, String slug, String username, String avatar) {}

    public AchievementDTO(UserAchievement a, String slug) {
        this(a.getId(), a.getType(),
                new Person(a.getSubjectUsername() == null ? a.getPersonTmdbId() : null,
                        a.getPersonName(), a.getPersonProfilePath(), slug,
                        a.getSubjectUsername(), a.getSubjectAvatar()),
                a.getFilms(), a.isHidden(), a.getAchievedAt(), null,
                UserAchievement.ehReliquia(a.getType()) ? a.colecao() : null);
    }

    public AchievementDTO comRaridade(Double rarity) {
        return new AchievementDTO(id, type, person, films, hidden, achievedAt, rarity, franchiseTmdbId);
    }
}

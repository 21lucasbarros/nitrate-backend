package com.lucasbarros.nitrate.dto;

import com.lucasbarros.nitrate.entities.UserAchievement;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * conquista no perfil; `hidden` só aparece como true para a dona (visitantes nem recebem as ocultas).
 * `rarity`: nas relíquias, a porcentagem das contas do Nitrate que têm a mesma; nula nas outras.
 * `franchiseTmdbId`: nas relíquias, a coleção do TMDB da franquia (na de era, o assunto é o ator).
 * `level`: "CHAPTER" no capítulo de um universo (`chapterOf` é a chave do universo) e "RETIRED" na era
 * arquivada (ver Hierarquia); nulo nas outras. `chapters` e `chaptersTotal`: no perfil, na relíquia de um
 * universo, os capítulos que a conta fechou e quantos o universo tem (nulo se não deu para contar).
 * `inProgress`: true só no card de um universo ainda não completo, que junta os capítulos e não é uma
 * conquista (`id` nulo).
 */
public record AchievementDTO(Long id, String type, Person person, int films, boolean hidden, Instant achievedAt,
                             Double rarity, Long franchiseTmdbId, String level, Long chapterOf,
                             List<AchievementDTO> chapters, Integer chaptersTotal, Boolean inProgress) {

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
                UserAchievement.ehReliquia(a.getType()) ? a.colecao() : null,
                a.level(), a.getChapterOf(), null, null, null);
    }

    /**
     * O card de um universo que a conta ainda não completou: os capítulos que ela fechou, com a data do
     * mais recente. Fica oculto quando todos os capítulos estão.
     */
    public static AchievementDTO emAndamento(Long universo, String nome, String slug, List<AchievementDTO> capitulos,
                                             Integer total) {
        Instant ultimo = capitulos.stream().map(AchievementDTO::achievedAt).filter(Objects::nonNull)
                .max(Instant::compareTo).orElse(null);
        boolean oculto = capitulos.stream().allMatch(AchievementDTO::hidden);
        return new AchievementDTO(null, UserAchievement.FRANQUIA_COMPLETA, new Person(universo, nome, null, slug, null, null),
                0, oculto, ultimo, null, universo, null, null, List.copyOf(capitulos), total, true);
    }

    public AchievementDTO comRaridade(Double rarity) {
        return new AchievementDTO(id, type, person, films, hidden, achievedAt, rarity, franchiseTmdbId, level, chapterOf,
                chapters, chaptersTotal, inProgress);
    }

    public AchievementDTO comCapitulos(List<AchievementDTO> chapters, Integer chaptersTotal) {
        return new AchievementDTO(id, type, person, films, hidden, achievedAt, rarity, franchiseTmdbId, level, chapterOf,
                List.copyOf(chapters), chaptersTotal, inProgress);
    }
}

package com.lucasbarros.nitrate.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Cópia de tudo o que o Nitrate guarda sobre a pessoa (LGPD, art. 18: acesso e portabilidade).
 * Tem o e-mail, então só sai em /users/me/export, para a própria pessoa.
 */
public record AccountExportDTO(
        Instant exportedAt,
        Profile profile,
        List<DiaryEntry> diary,
        List<WatchlistEntry> watchlist,
        List<Film> favorites,
        List<FavoritePerson> favoritePeople,
        List<FilmList> lists,
        List<Comment> comments,
        List<ReviewLike> reviewLikes,
        List<String> following,
        List<String> followers,
        List<SeriesDiaryEntry> seriesDiary,
        List<SeriesWatchlistEntry> seriesWatchlist,
        List<ListComment> listComments,
        List<ListInteraction> listLikes,
        List<ListInteraction> savedLists,
        List<SeriesComment> seriesComments,
        List<SeriesReviewLike> seriesReviewLikes,
        List<Achievement> achievements,
        List<Badge> badges,
        Taste tasteProfile,
        List<Film> dismissedRecommendations,
        List<Collaboration> collaborations,
        List<FilmPoster> posters) {

    /** o pôster que a pessoa escolheu para um filme no perfil (caminho do TMDB) */
    public record FilmPoster(Film film, String posterPath) {}

    public record Show(String name, Integer firstAirYear, Long tmdbId) {}

    /** `season` nulo = a série inteira */
    public record SeriesDiaryEntry(Show series, Integer season, Integer episode, LocalDate watchedOn, Double rating, boolean liked,
                                   String review, boolean spoiler, Instant createdAt) {}

    public record SeriesWatchlistEntry(Show series, Instant addedAt) {}

    public record Profile(String name, String username, String email, String bio,
                          String twitter, String instagram, Instant createdAt,
                          Instant termsAcceptedAt, boolean emailVerified, Instant lastSeenAt) {}

    public record Film(String title, Integer releaseYear, Long tmdbId) {}

    public record DiaryEntry(Film film, LocalDate watchedOn, Double rating, boolean liked, boolean rewatch,
                             String review, boolean spoiler, Instant createdAt) {}

    /** ator/atriz ("actor") ou diretor(a) ("director") favorito, na ordem do perfil */
    public record FavoritePerson(String kind, String name, Long tmdbId) {}

    public record WatchlistEntry(Film film, Instant addedAt) {}

    /** comentário que a pessoa fez na review de alguém */
    public record Comment(Film film, String reviewAuthor, String text, Instant createdAt) {}

    /** review de alguém que a pessoa curtiu */
    public record ReviewLike(Film film, String reviewAuthor, Instant likedAt) {}

    public record FilmList(String name, String description, boolean isPublic, List<Film> films, List<Show> series,
                           Instant createdAt) {}

    /** comentário que a pessoa fez numa lista (dela ou de alguém) */
    public record ListComment(String list, String listOwner, String text, Instant createdAt) {}

    /** lista de alguém que a pessoa curtiu ou salvou */
    public record ListInteraction(String list, String listOwner, Instant at) {}

    /** comentário que a pessoa fez no registro de série de alguém */
    public record SeriesComment(Show series, String reviewAuthor, String text, Instant createdAt) {}

    /** registro de série de alguém que a pessoa curtiu */
    public record SeriesReviewLike(Show series, String reviewAuthor, Instant likedAt) {}

    /**
     * `subjectUsername` preenchido quando o assunto é uma conta do Nitrate; senão, uma pessoa do TMDB.
     * `franchiseTmdbId`: na era, a franquia. `level`: "CHAPTER" no capítulo de um universo (`chapterOf`, a
     * chave dele) e "RETIRED" na era arquivada; nulo nas outras. Todas vão, inclusive as arquivadas.
     */
    public record Achievement(String type, String personName, Long personTmdbId, String subjectUsername, int films,
                              boolean hidden, Instant achievedAt, Long franchiseTmdbId, String level, Long chapterOf) {}

    public record Badge(String type, Instant awardedAt) {}

    /** o quiz de gosto; nulo se a pessoa nunca respondeu */
    public record Taste(List<String> genres, List<String> answers, List<String> eras, List<Long> seedMovieIds,
                        Instant updatedAt) {}

    /**
     * review (ou registro de série) em conjunto. `role` = "author" (a pessoa convidou) ou "invitee"
     * (foi convidada); `with` é o @ da outra pessoa; `kind` = "movie" ou "series".
     */
    public record Collaboration(String kind, String title, Long tmdbId, String role, String with, String status,
                                boolean sharedText, Instant createdAt, Instant respondedAt) {}
}

package com.lucasbarros.nitrate.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** números do painel de admin (GET /admin/stats) */
public record AdminStatsDTO(
        Users users,
        Content content,
        List<Day> days,
        List<RatingBucket> ratings,
        List<TopTitle> topMovies,
        List<TopTitle> topSeries,
        List<RecentReview> recentReviews,
        List<RecentUser> recentUsers,
        List<TopUser> topReviewers,
        List<FollowedUser> topFollowed) {

    /**
     * `active*`: quem usou o site logado no período (ver User.lastSeenAt). O registro começou com
     * esta versão, então nos primeiros dias os números ficam abaixo do real. `newPrev7d`: cadastros
     * da semana anterior (de 14 a 7 dias atrás), para comparar. `withLogs`: quem já registrou ao
     * menos um filme ou uma série.
     */
    public record Users(long total, long new7d, long new30d, long newPrev7d, long active1d, long active7d,
                        long active30d, long verified, long withLogs) {
    }

    /** `logsPrev7d`: registros de filmes e séries da semana anterior (de 14 a 7 dias atrás) */
    public record Content(long reviews, long reviews7d, long reviews30d, long writtenReviews, long movies,
                          long reviewLikes, long reviewComments, long lists, long listLikes, long listComments,
                          long follows, long watchlist, long badges,
                          long seriesReviews, long seriesReviews7d, long seriesReviews30d, long seriesWrittenReviews,
                          long series, long seriesReviewLikes, long seriesReviewComments, long seriesWatchlist,
                          long achievements, long logsPrev7d) {
    }

    /**
     * um dia do gráfico (fuso de São Paulo): cadastros, registros de filmes, registros de séries e
     * pessoas que registraram algo
     */
    public record Day(LocalDate date, long signups, long reviews, long seriesReviews, long reviewers) {
    }

    /** quantas notas de filmes e séries caíram em cada valor (0,5 a 5) */
    public record RatingBucket(double rating, long count) {
    }

    /** filme ou série mais registrado nos últimos 30 dias; `id` só nos filmes (a página usa o slug) */
    public record TopTitle(Long id, long tmdbId, String slug, String title, Integer year, String posterPath,
                           long logs, Double avgRating) {
    }

    /** `kind`: "movie" ou "series"; `excerpt`: começo do texto, com a marcação do editor */
    public record RecentReview(long id, String kind, UserSummaryDTO user, String title, Integer year,
                               String posterPath, Double rating, String excerpt, boolean spoiler,
                               Instant createdAt) {
    }

    public record RecentUser(UserSummaryDTO user, Instant createdAt, Instant lastSeenAt, long reviews) {
    }

    public record TopUser(UserSummaryDTO user, long reviews) {
    }

    public record FollowedUser(UserSummaryDTO user, long followers) {
    }
}

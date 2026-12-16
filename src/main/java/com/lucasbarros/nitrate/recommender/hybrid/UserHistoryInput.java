package com.lucasbarros.nitrate.recommender.hybrid;

import com.lucasbarros.nitrate.taste.TasteMatcher.Preferencias;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

/**
 * Todos os sinais comportamentais e declarados de um usuário usados pelo motor híbrido.
 * Desacoplado de entidades JPA para funcionar tanto contra PostgreSQL quanto em avaliação offline.
 */
public record UserHistoryInput(
        Long userId,
        List<ReviewSignal> reviews,
        List<Long> favoriteFilmIds,
        List<FavoritePersonSignal> favoritePeople,
        List<Long> watchlistMovieIds,
        List<Long> dismissedMovieIds,
        List<Long> quizSeedMovieIds,
        Preferencias quizPreferences
) {
    public record ReviewSignal(
            Long movieId,
            Double rating,
            boolean liked,
            boolean rewatch,
            LocalDate watchedOn,
            Instant createdAt
    ) {
        public LocalDate effectiveDate() {
            if (watchedOn != null) return watchedOn;
            if (createdAt != null) return createdAt.atZone(ZoneOffset.UTC).toLocalDate();
            return LocalDate.now();
        }
    }

    public record FavoritePersonSignal(
            boolean actor,
            Long tmdbId,
            String name,
            int position
    ) {
        public String canonicalKey() {
            if (tmdbId != null) return "tmdb:" + tmdbId;
            return "name:" + MovieFeatures.normalize(name);
        }
    }
}

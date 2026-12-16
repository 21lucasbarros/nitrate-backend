package com.lucasbarros.nitrate.recommender.hybrid;

import com.lucasbarros.nitrate.recommender.RecommendationExplainer.NivelSinal;
import com.lucasbarros.nitrate.recommender.hybrid.MovieFeatures.CastFeature;
import com.lucasbarros.nitrate.recommender.hybrid.MovieFeatures.IdName;
import com.lucasbarros.nitrate.recommender.hybrid.UserHistoryInput.FavoritePersonSignal;
import com.lucasbarros.nitrate.recommender.hybrid.UserHistoryInput.ReviewSignal;
import com.lucasbarros.nitrate.taste.TasteMatcher.Preferencias;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Estágio 0: Perfil cinematográfico completo e contínuo do usuário.
 *
 * Constrói a partir de TODO o histórico (sem descartar após 5 filmes):
 * - Calibração pessoal de notas (média e desvio-padrão com suavização bayesiana -> sinal contínuo [-1, +1]);
 * - Reconhecimento de favoritos do perfil (Top 5), reassistidos (rewatch), watchlist e dispensados;
 * - Duplo horizonte temporal: momento recente (60d) + gosto estrutural de longo prazo (730d);
 * - Afinidades bayesianas COM SINAL (+/-) para diretores, atores, keywords, gêneros, pares de gêneros,
 *   décadas e idiomas (capturando tanto entusiasmo recorrente quanto aversões aprendidas);
 * - Inteligência de franquias (fã acompanhando vs. filme isolado vs. seletivo vs. rejeitada);
 * - Seleção de até 24 âncoras diversificadas + detecção de 2 a 4 facetas/clusters do gosto.
 */
public class UserTasteProfile {

    // Duplo horizonte temporal (evolução do gosto sem esquecer a identidade do usuário)
    private static final double HORIZONTE_RECENTE_DIAS = 60.0;
    private static final double HORIZONTE_LONGO_DIAS = 730.0;
    private static final double PESO_RECENTE = 0.45;
    private static final double PESO_LONGO = 0.55;

    // Priors de suavização bayesiana por tipo de entidade
    private static final double PRIOR_DIRETOR = 1.4;
    private static final double PRIOR_ATOR = 1.9;
    private static final double PRIOR_KEYWORD = 2.0;
    private static final double PRIOR_PAR_GENERO = 2.5;
    private static final double PRIOR_GENERO = 3.5;
    private static final double PRIOR_DECADA = 3.0;
    private static final double PRIOR_IDIOMA = 2.5;

    public static final int MAX_ANCHORS = 24;
    public static final int MAX_REJECTED_ANCHORS = 20;
    public static final int MAX_DISMISSED_ANCHORS = 20;
    private static final int MAX_FACETS = 4;

    public enum FranchiseStatus { FAN, SINGLE_POSITIVE, SELECTIVE, REJECTED, NEUTRAL }

    public record FranchiseAffinity(
            Long franchiseId,
            String franchiseName,
            int watchedCount,
            int positiveCount,
            int negativeCount,
            double meanSignal,
            double approvalRate,
            LocalDate latestWatchedReleaseDate,
            FranchiseStatus status,
            List<Long> positiveMovieIds,
            List<String> positiveTitles
    ) {}

    public record MovieInteraction(
            Long movieId,
            MovieFeatures features,
            double signal,           // [-1.0, +1.0]
            double timeWeight,       // (0.15, 1.0]
            double combinedWeight,   // |signal| * timeWeight
            boolean profileFavorite,
            boolean rewatch,
            boolean liked,
            Double latestRating,
            LocalDate lastWatchedDate,
            NivelSinal explanationLevel
    ) {}

    public record Anchor(
            Long movieId,
            MovieFeatures features,
            double weight,           // sempre positivo
            double signal,
            boolean recent,
            boolean profileFavorite,
            boolean rewatch,
            int facetIndex
    ) {}

    public record TasteFacet(
            int index,
            Anchor medoid,
            double totalWeight
    ) {}

    public static final class EntityStats {
        int positiveCount;
        int negativeCount;
        int totalCount;
        double weightedSignedSum;
        double weightedAbsSum;
        Long localId;
        Long tmdbId;
        String displayName;
        final Map<String, Double> positiveGenres = new HashMap<>();
        double maxPositiveGenre = -1.0;

        public double affinity(double priorK) {
            return weightedSignedSum / (weightedAbsSum + priorK);
        }

        double maxPositiveGenreWeight() {
            if (maxPositiveGenre < 0.0) {
                double m = 0.0;
                for (Double v : positiveGenres.values()) {
                    if (v != null && v > m) m = v;
                }
                maxPositiveGenre = m;
            }
            return maxPositiveGenre;
        }

        public double approvalRate() {
            int judged = positiveCount + negativeCount;
            return judged == 0 ? 1.0 : (double) positiveCount / judged;
        }

        public int positiveCount() { return positiveCount; }
        public int negativeCount() { return negativeCount; }
        public int totalCount() { return totalCount; }
        public Long localId() { return localId; }
        public Long tmdbId() { return tmdbId; }
        public String displayName() { return displayName; }
    }

    private final Long userId;
    private final double userMeanRating;
    private final double userStdRating;
    private final int ratedMoviesCount;
    private final int positiveMoviesCount;
    private final int distinctWatchedCount;

    private final Set<Long> seenMovieIds;
    private final Set<Long> watchlistMovieIds;
    private final Set<Long> dismissedMovieIds;
    private final Set<Long> profileFavoriteFilmIds;
    private final Preferencias quizPreferences;

    private final Map<Long, MovieInteraction> interactionsByMovie;
    private final Map<Long, NivelSinal> explanationSignals;
    private final List<Anchor> positiveAnchors;
    private final List<MovieInteraction> rejectedAnchors;
    private final List<MovieFeatures> dismissedAnchors;
    private final List<TasteFacet> facets;

    private final Map<String, EntityStats> directorAffinities;
    private final Map<String, EntityStats> actorAffinities;
    // Índices O(1) pré-construídos por tmdbId, localId e nome normalizado (evita varredura O(N) e alocações String)
    private final Map<Long, EntityStats> directorByTmdbId;
    private final Map<Long, EntityStats> directorByLocalId;
    private final Map<String, EntityStats> directorByNormName;
    private final Map<Long, EntityStats> actorByTmdbId;
    private final Map<Long, EntityStats> actorByLocalId;
    private final Map<String, EntityStats> actorByNormName;

    private final Map<String, EntityStats> keywordAffinities;
    private final Map<String, EntityStats> genreAffinities;
    private final Map<String, EntityStats> genrePairAffinities;
    private final Map<Integer, EntityStats> decadeAffinities;
    private final Map<String, EntityStats> languageAffinities;
    private final Map<String, FranchiseAffinity> franchiseAffinities;

    private final Map<Long, FavoritePersonSignal> declaredDirectorsByTmdbId;
    private final Map<String, FavoritePersonSignal> declaredDirectorsByName;
    private final Map<Long, FavoritePersonSignal> declaredActorsByTmdbId;
    private final Map<String, FavoritePersonSignal> declaredActorsByName;

    private final Map<String, Double> userPositiveGenres;
    private final double maxUserPositiveGenre;

    private UserTasteProfile(
            Long userId,
            double userMeanRating,
            double userStdRating,
            int ratedMoviesCount,
            int positiveMoviesCount,
            int distinctWatchedCount,
            Set<Long> seenMovieIds,
            Set<Long> watchlistMovieIds,
            Set<Long> dismissedMovieIds,
            Set<Long> profileFavoriteFilmIds,
            Preferencias quizPreferences,
            Map<Long, MovieInteraction> interactionsByMovie,
            Map<Long, NivelSinal> explanationSignals,
            List<Anchor> positiveAnchors,
            List<MovieInteraction> rejectedAnchors,
            List<MovieFeatures> dismissedAnchors,
            List<TasteFacet> facets,
            Map<String, EntityStats> directorAffinities,
            Map<String, EntityStats> actorAffinities,
            Map<String, EntityStats> keywordAffinities,
            Map<String, EntityStats> genreAffinities,
            Map<String, EntityStats> genrePairAffinities,
            Map<Integer, EntityStats> decadeAffinities,
            Map<String, EntityStats> languageAffinities,
            Map<String, FranchiseAffinity> franchiseAffinities,
            Map<String, FavoritePersonSignal> declaredDirectorsByKey,
            Map<String, FavoritePersonSignal> declaredDirectorsByName,
            Map<String, FavoritePersonSignal> declaredActorsByKey,
            Map<String, FavoritePersonSignal> declaredActorsByName,
            Map<String, Double> userPositiveGenres
    ) {
        this.userId = userId;
        this.userMeanRating = userMeanRating;
        this.userStdRating = userStdRating;
        this.ratedMoviesCount = ratedMoviesCount;
        this.positiveMoviesCount = positiveMoviesCount;
        this.distinctWatchedCount = distinctWatchedCount;
        this.seenMovieIds = seenMovieIds;
        this.watchlistMovieIds = watchlistMovieIds;
        this.dismissedMovieIds = dismissedMovieIds;
        this.profileFavoriteFilmIds = profileFavoriteFilmIds;
        this.quizPreferences = quizPreferences;
        this.interactionsByMovie = interactionsByMovie;
        this.explanationSignals = explanationSignals;
        this.positiveAnchors = positiveAnchors;
        this.rejectedAnchors = rejectedAnchors;
        this.dismissedAnchors = dismissedAnchors;
        this.facets = facets;
        this.directorAffinities = directorAffinities;
        this.actorAffinities = actorAffinities;
        this.directorByTmdbId = new HashMap<>(directorAffinities.size() * 2);
        this.directorByLocalId = new HashMap<>(directorAffinities.size() * 2);
        this.directorByNormName = new HashMap<>(directorAffinities.size() * 2);
        indexPersonStats(directorAffinities, this.directorByTmdbId, this.directorByLocalId, this.directorByNormName);

        this.actorByTmdbId = new HashMap<>(actorAffinities.size() * 2);
        this.actorByLocalId = new HashMap<>(actorAffinities.size() * 2);
        this.actorByNormName = new HashMap<>(actorAffinities.size() * 2);
        indexPersonStats(actorAffinities, this.actorByTmdbId, this.actorByLocalId, this.actorByNormName);

        this.keywordAffinities = keywordAffinities;
        this.genreAffinities = genreAffinities;
        this.genrePairAffinities = genrePairAffinities;
        this.decadeAffinities = decadeAffinities;
        this.languageAffinities = languageAffinities;
        this.franchiseAffinities = franchiseAffinities;

        this.declaredDirectorsByTmdbId = indexDeclaredByTmdbId(declaredDirectorsByKey);
        this.declaredDirectorsByName = declaredDirectorsByName;
        this.declaredActorsByTmdbId = indexDeclaredByTmdbId(declaredActorsByKey);
        this.declaredActorsByName = declaredActorsByName;

        this.userPositiveGenres = userPositiveGenres;
        double maxG = 0.0;
        for (Double v : userPositiveGenres.values()) {
            if (v != null && v > maxG) maxG = v;
        }
        this.maxUserPositiveGenre = maxG;
    }

    private static void indexPersonStats(Map<String, EntityStats> source,
                                         Map<Long, EntityStats> byTmdbId,
                                         Map<Long, EntityStats> byLocalId,
                                         Map<String, EntityStats> byNormName) {
        for (EntityStats e : source.values()) {
            if (e.tmdbId != null) byTmdbId.putIfAbsent(e.tmdbId, e);
            if (e.localId != null) byLocalId.putIfAbsent(e.localId, e);
            if (e.displayName != null && !e.displayName.isBlank()) {
                byNormName.putIfAbsent(MovieFeatures.normalize(e.displayName), e);
            }
        }
    }

    private static Map<Long, FavoritePersonSignal> indexDeclaredByTmdbId(Map<String, FavoritePersonSignal> declared) {
        if (declared == null || declared.isEmpty()) return Map.of();
        Map<Long, FavoritePersonSignal> map = new HashMap<>(declared.size() * 2);
        for (FavoritePersonSignal fp : declared.values()) {
            if (fp.tmdbId() != null) map.putIfAbsent(fp.tmdbId(), fp);
        }
        return map;
    }

    public static UserTasteProfile build(UserHistoryInput input,
                                         Map<Long, MovieFeatures> movieMap,
                                         Map<String, Double> genreIdf,
                                         LocalDate hoje) {
        List<ReviewSignal> reviews = new ArrayList<>(input.reviews() == null ? List.of() : input.reviews());
        // Mais recente primeiro pela data assistida, depois createdAt
        reviews.sort(Comparator.comparing(ReviewSignal::watchedOn, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(ReviewSignal::createdAt, Comparator.nullsLast(Comparator.reverseOrder())));

        Set<Long> seenIds = new HashSet<>();
        Set<Long> favFilmIds = new LinkedHashSet<>(input.favoriteFilmIds() == null ? List.of() : input.favoriteFilmIds());
        Set<Long> watchlistIds = new LinkedHashSet<>(input.watchlistMovieIds() == null ? List.of() : input.watchlistMovieIds());
        Set<Long> dismissedIds = new LinkedHashSet<>(input.dismissedMovieIds() == null ? List.of() : input.dismissedMovieIds());
        List<Long> quizSeeds = input.quizSeedMovieIds() == null ? List.of() : input.quizSeedMovieIds();

        // Consolida múltiplas entradas do mesmo filme (mantendo opinião mais recente + detectando rewatch)
        Map<Long, ReviewSignal> latestByMovie = new LinkedHashMap<>();
        Map<Long, Integer> watchCountByMovie = new HashMap<>();
        Set<Long> rewatchedMovies = new HashSet<>();
        for (ReviewSignal r : reviews) {
            if (r.movieId() == null) continue;
            seenIds.add(r.movieId());
            watchCountByMovie.merge(r.movieId(), 1, Integer::sum);
            if (r.rewatch()) rewatchedMovies.add(r.movieId());
            latestByMovie.putIfAbsent(r.movieId(), r);
        }
        for (Map.Entry<Long, Integer> e : watchCountByMovie.entrySet()) {
            if (e.getValue() >= 2) rewatchedMovies.add(e.getKey());
        }
        seenIds.addAll(favFilmIds);
        seenIds.addAll(quizSeeds);

        // 1. Calibração pessoal de notas (média e desvio-padrão com suavização bayesiana)
        List<Double> notas = new ArrayList<>();
        for (ReviewSignal r : latestByMovie.values()) {
            if (r.rating() != null) notas.add(r.rating());
        }
        int nRated = notas.size();
        double rawMean = nRated == 0 ? 3.5 : notas.stream().mapToDouble(Double::doubleValue).average().orElse(3.5);
        double smoothMean = (nRated * rawMean + 5.0 * 3.5) / (nRated + 5.0);
        double variance = 0.0;
        for (double r : notas) {
            double d = r - rawMean;
            variance += d * d;
        }
        double rawStd = nRated <= 1 ? 0.85 : Math.sqrt(variance / nRated);
        double smoothStd = Math.max(0.75, (nRated * rawStd + 5.0 * 0.85) / (nRated + 5.0));

        // 2. Consolida interações calibradas para cada filme do histórico
        Map<Long, MovieInteraction> interactions = new LinkedHashMap<>();
        Map<Long, NivelSinal> explanationSignals = new HashMap<>();
        int positiveCount = 0;

        for (Map.Entry<Long, ReviewSignal> entry : latestByMovie.entrySet()) {
            Long movieId = entry.getKey();
            ReviewSignal r = entry.getValue();
            MovieFeatures mf = movieMap.get(movieId);
            boolean isFav = favFilmIds.contains(movieId);
            boolean isRewatch = rewatchedMovies.contains(movieId);

            double signal = computeCalibratedSignal(r.rating(), r.liked(), isRewatch, isFav, smoothMean, smoothStd);
            long dias = Math.max(0, ChronoUnit.DAYS.between(r.effectiveDate(), hoje));
            double timeWeight = dualHorizonWeight(dias);
            if (isFav) timeWeight = Math.max(timeWeight, 0.90);

            NivelSinal nivel = classifySignalLevel(r.rating(), r.liked(), isFav, signal);
            explanationSignals.put(movieId, nivel);

            if (signal >= 0.20) positiveCount++;
            if (mf != null) {
                interactions.put(movieId, new MovieInteraction(
                        movieId, mf, signal, timeWeight, Math.abs(signal) * timeWeight,
                        isFav, isRewatch, r.liked(), r.rating(), r.effectiveDate(), nivel));
            }
        }

        // Filmes nos Top 5 Favoritos do perfil que ainda não tinham review
        for (Long favId : favFilmIds) {
            if (interactions.containsKey(favId)) continue;
            MovieFeatures mf = movieMap.get(favId);
            explanationSignals.putIfAbsent(favId, NivelSinal.ADOROU);
            positiveCount++;
            if (mf != null) {
                interactions.put(favId, new MovieInteraction(
                        favId, mf, 0.95, 0.92, 0.95 * 0.92,
                        true, false, true, 5.0, hoje, NivelSinal.ADOROU));
            }
        }

        // Sementes do questionário de onboarding (perdem força conforme o histórico real cresce)
        double quizFactor = positiveCount == 0 ? 0.72 : (positiveCount < 5 ? 0.50 : 0.25);
        for (Long seedId : quizSeeds) {
            explanationSignals.putIfAbsent(seedId, NivelSinal.QUESTIONARIO);
            if (interactions.containsKey(seedId)) continue;
            MovieFeatures mf = movieMap.get(seedId);
            if (mf != null && positiveCount < 10) {
                interactions.put(seedId, new MovieInteraction(
                        seedId, mf, quizFactor, 0.70, quizFactor * 0.70,
                        false, false, false, null, hoje, NivelSinal.QUESTIONARIO));
            }
        }

        // 3. Indexa pessoas favoritas declaradas (por tmdb_id e por nome)
        Map<String, FavoritePersonSignal> declDirKey = new HashMap<>();
        Map<String, FavoritePersonSignal> declDirName = new HashMap<>();
        Map<String, FavoritePersonSignal> declActKey = new HashMap<>();
        Map<String, FavoritePersonSignal> declActName = new HashMap<>();
        if (input.favoritePeople() != null) {
            for (FavoritePersonSignal fp : input.favoritePeople()) {
                if (fp.actor()) {
                    declActKey.put(fp.canonicalKey(), fp);
                    declActName.put(MovieFeatures.normalize(fp.name()), fp);
                } else {
                    declDirKey.put(fp.canonicalKey(), fp);
                    declDirName.put(MovieFeatures.normalize(fp.name()), fp);
                }
            }
        }

        // 4. Acumula afinidades assinadas (+/-) sobre TODO o histórico
        Map<String, EntityStats> dirStats = new HashMap<>();
        Map<String, EntityStats> actStats = new HashMap<>();
        Map<String, EntityStats> kwStats = new HashMap<>();
        Map<String, EntityStats> genreStats = new HashMap<>();
        Map<String, EntityStats> pairStats = new HashMap<>();
        Map<Integer, EntityStats> decadeStats = new HashMap<>();
        Map<String, EntityStats> langStats = new HashMap<>();
        Map<String, Double> userPosGenres = new HashMap<>();

        // Estado acumulado de franquias
        Map<String, FranchiseAccumulator> franchiseAcc = new HashMap<>();

        for (MovieInteraction mi : interactions.values()) {
            // Apenas assistido sem nota nem curtida (signal == 0) não distorce afinidades
            if (Math.abs(mi.signal()) < 0.05) continue;
            MovieFeatures mf = mi.features();
            double sig = mi.signal();
            double tw = mi.timeWeight();

            // Diretor
            String dKey = mf.directorCanonicalKey();
            if (dKey != null) {
                recordEntity(dirStats, dKey, mf.directorId(), mf.directorTmdbId(), mf.directorName(),
                        sig, tw, 1.0, mf.genres());
            }

            // Atores ponderados por papel
            for (CastFeature c : mf.cast()) {
                recordEntity(actStats, c.canonicalKey(), c.actorId(), c.actorTmdbId(), c.actorName(),
                        sig, tw, c.role().getRelevance(), mf.genres());
            }

            // Keywords temáticas (ignora ruído geográfico/técnico do TMDB)
            for (IdName kw : mf.keywords()) {
                if (KeywordTranslator.isNoise(kw.name())) continue;
                recordEntity(kwStats, MovieFeatures.normalize(kw.name()), kw.id(), null, kw.name(),
                        sig, tw, 1.0, List.of());
            }

            // Gêneros e pares de gêneros
            for (IdName g : mf.genres()) {
                String gNorm = MovieFeatures.normalize(g.name());
                recordEntity(genreStats, gNorm, g.id(), null, g.name(), sig, tw, 1.0, List.of());
                if (sig > 0.15) {
                    userPosGenres.merge(gNorm, sig * tw, Double::sum);
                }
            }
            for (String pair : mf.genrePairs()) {
                recordEntity(pairStats, pair, null, null, pair, sig, tw, 1.0, List.of());
            }

            // Década e idioma (só idiomas não-en ganham destaque especial, mas registramos todos)
            if (mf.decade() != null) {
                recordEntity(decadeStats, mf.decade(), null, null, mf.decade() + "s", sig, tw, 1.0, List.of());
            }
            if (mf.originalLanguage() != null && !mf.originalLanguage().isBlank()) {
                String lang = MovieFeatures.normalize(mf.originalLanguage());
                recordEntity(langStats, lang, null, null, lang, sig, tw, 1.0, List.of());
            }

            // Franquia
            String fKey = mf.franchiseKey();
            if (fKey != null) {
                FranchiseAccumulator acc = franchiseAcc.computeIfAbsent(fKey,
                        k -> new FranchiseAccumulator(mf.franchiseId(), mf.franchiseName()));
                acc.watchedCount++;
                acc.signalSum += sig;
                if (sig >= 0.20) {
                    acc.positiveCount++;
                    acc.positiveMovieIds.add(mf.id());
                    acc.positiveTitles.add(mf.title());
                } else if (sig <= -0.25) {
                    acc.negativeCount++;
                }
                if (mf.releaseDate() != null
                        && (acc.latestReleaseDate == null || mf.releaseDate().isAfter(acc.latestReleaseDate))) {
                    acc.latestReleaseDate = mf.releaseDate();
                }
            }
        }

        // Watchlist como sinal implícito leve de interesse futuro (+0.22 em keywords/pares/diretores)
        for (Long wId : watchlistIds) {
            if (seenIds.contains(wId)) continue;
            MovieFeatures mf = movieMap.get(wId);
            if (mf == null) continue;
            double sig = 0.22;
            double tw = 0.65;
            if (mf.directorCanonicalKey() != null) {
                recordEntity(dirStats, mf.directorCanonicalKey(), mf.directorId(), mf.directorTmdbId(),
                        mf.directorName(), sig, tw, 0.5, mf.genres());
            }
            for (IdName kw : mf.keywords()) {
                recordEntity(kwStats, MovieFeatures.normalize(kw.name()), kw.id(), null, kw.name(),
                        sig, tw, 0.6, List.of());
            }
            for (String pair : mf.genrePairs()) {
                recordEntity(pairStats, pair, null, null, pair, sig, tw, 0.5, List.of());
            }
        }

        Map<String, FranchiseAffinity> franchiseMap = new HashMap<>();
        for (Map.Entry<String, FranchiseAccumulator> e : franchiseAcc.entrySet()) {
            franchiseMap.put(e.getKey(), e.getValue().build());
        }

        // 5. Seleção de âncoras positivas diversificadas (até 24) + detecção de facetas
        List<MovieInteraction> positivePool = new ArrayList<>();
        List<MovieInteraction> watchedFallback = new ArrayList<>();
        List<MovieInteraction> rejectedPool = new ArrayList<>();
        for (MovieInteraction mi : interactions.values()) {
            if (mi.signal() >= 0.18) {
                positivePool.add(mi);
            } else if (mi.signal() <= -0.28) {
                rejectedPool.add(mi);
            } else if (Math.abs(mi.signal()) < 0.05 && mi.explanationLevel() == NivelSinal.ASSISTIU) {
                watchedFallback.add(mi);
            }
        }

        // Fallback: se o usuário só registrou filmes sem nota nem curtida, usa os mais recentes com peso suave
        if (positivePool.isEmpty() && !watchedFallback.isEmpty()) {
            watchedFallback.sort(Comparator.comparing(MovieInteraction::lastWatchedDate, Comparator.reverseOrder()));
            int lim = Math.min(8, watchedFallback.size());
            for (int i = 0; i < lim; i++) {
                MovieInteraction w = watchedFallback.get(i);
                positivePool.add(new MovieInteraction(
                        w.movieId(), w.features(), 0.45, w.timeWeight(), 0.45 * w.timeWeight(),
                        false, false, false, null, w.lastWatchedDate(), NivelSinal.ASSISTIU));
            }
        }

        List<Anchor> anchors = selectDiverseAnchors(positivePool, genreIdf, hoje);
        List<TasteFacet> facets = buildFacets(anchors, genreIdf);
        // Atribui cada âncora à sua faceta mais próxima
        anchors = assignAnchorsToFacets(anchors, facets, genreIdf);

        rejectedPool.sort(Comparator.comparingDouble(MovieInteraction::combinedWeight).reversed());
        if (rejectedPool.size() > MAX_REJECTED_ANCHORS) {
            rejectedPool = new ArrayList<>(rejectedPool.subList(0, MAX_REJECTED_ANCHORS));
        }

        List<MovieFeatures> dismissedFeatures = new ArrayList<>();
        for (Long dId : dismissedIds) {
            if (dismissedFeatures.size() >= MAX_DISMISSED_ANCHORS) break;
            MovieFeatures mf = movieMap.get(dId);
            if (mf != null) dismissedFeatures.add(mf);
        }

        return new UserTasteProfile(
                input.userId(),
                smoothMean,
                smoothStd,
                nRated,
                positiveCount,
                latestByMovie.size(),
                Set.copyOf(seenIds),
                Set.copyOf(watchlistIds),
                Set.copyOf(dismissedIds),
                Set.copyOf(favFilmIds),
                input.quizPreferences(),
                Map.copyOf(interactions),
                Map.copyOf(explanationSignals),
                List.copyOf(anchors),
                List.copyOf(rejectedPool),
                List.copyOf(dismissedFeatures),
                List.copyOf(facets),
                dirStats,
                actStats,
                kwStats,
                genreStats,
                pairStats,
                decadeStats,
                langStats,
                franchiseMap,
                declDirKey,
                declDirName,
                declActKey,
                declActName,
                userPosGenres
        );
    }

    /**
     * Calibra a interação em [-1.0, +1.0]:
     * - Combina desvio pessoal (z-score) com âncora absoluta (3.0 = neutro) para equilibrar
     *   usuários muito exigentes e muito generosos;
     * - Incorpora curtida, rewatch e Top 5 favoritos do perfil.
     */
    public static double computeCalibratedSignal(Double rating,
                                                 boolean liked,
                                                 boolean rewatch,
                                                 boolean profileFavorite,
                                                 double smoothMean,
                                                 double smoothStd) {
        if (profileFavorite) return 0.98;
        if (rating == null) {
            if (liked) return rewatch ? 0.78 : 0.62;
            return 0.0; // apenas assistiu sem avaliar
        }
        double zNorm = clamp((rating - smoothMean) / (2.0 * smoothStd), -1.0, 1.0);
        double absNorm = clamp((rating - 3.0) / 2.0, -1.0, 1.0);
        double base = 0.60 * zNorm + 0.40 * absNorm;

        // Proteção: notas <= 2.0 sem curtida são sempre rejeição clara; notas >= 4.5 são sempre positivas
        if (!liked && rating <= 2.0) {
            base = Math.min(base, -0.35 - (2.0 - rating) * 0.35);
        } else if (rating >= 4.5) {
            base = Math.max(base, 0.55 + (rating - 4.5) * 0.50);
        } else if (rating >= 3.5 && liked) {
            base = Math.max(base, 0.40);
        }

        if (liked) base += 0.16;
        if (rewatch && base > 0) base += 0.18;
        return clamp(base, -1.0, 1.0);
    }

    public static double dualHorizonWeight(long daysAgo) {
        long d = Math.max(0, daysAgo);
        return PESO_RECENTE * Math.exp(-d / HORIZONTE_RECENTE_DIAS)
                + PESO_LONGO * Math.exp(-d / HORIZONTE_LONGO_DIAS);
    }

    private static NivelSinal classifySignalLevel(Double rating, boolean liked, boolean isFav, double signal) {
        if (isFav || (rating != null && (rating >= 5.0 || (rating >= 4.5 && liked)))) {
            return NivelSinal.ADOROU;
        }
        if (liked || (rating != null && signal >= 0.18)) {
            return NivelSinal.AVALIOU_BEM;
        }
        return NivelSinal.ASSISTIU;
    }

    private static <K> void recordEntity(Map<K, EntityStats> map,
                                         K key,
                                         Long localId,
                                         Long tmdbId,
                                         String displayName,
                                         double signal,
                                         double timeWeight,
                                         double roleWeight,
                                         List<IdName> movieGenres) {
        EntityStats est = map.computeIfAbsent(key, k -> new EntityStats());
        if (est.localId == null && localId != null) est.localId = localId;
        if (est.tmdbId == null && tmdbId != null) est.tmdbId = tmdbId;
        if (est.displayName == null && displayName != null) est.displayName = displayName;

        double w = timeWeight * roleWeight;
        est.totalCount++;
        est.weightedSignedSum += signal * w;
        est.weightedAbsSum += w;
        if (signal >= 0.18 && roleWeight >= 0.5) {
            est.positiveCount++;
            for (IdName g : movieGenres) {
                est.positiveGenres.merge(MovieFeatures.normalize(g.name()), signal * w, Double::sum);
            }
        } else if (signal <= -0.25 && roleWeight >= 0.5) {
            est.negativeCount++;
        }
    }

    /**
     * Seleciona até MAX_ANCHORS filmes positivos representativos:
     * 1. Top favoritos do perfil (até 5);
     * 2. Recentes fortes (até 6 dos últimos 90 dias);
     * 3. Restante selecionado equilibrando força do sinal e diversidade estrutural (cobrindo todo o diário).
     */
    private static List<Anchor> selectDiverseAnchors(List<MovieInteraction> pool,
                                                     Map<String, Double> genreIdf,
                                                     LocalDate hoje) {
        if (pool.isEmpty()) return List.of();
        List<Anchor> chosen = new ArrayList<>(Math.min(MAX_ANCHORS, pool.size()));
        Set<Long> used = new HashSet<>();

        // 1. Favoritos do perfil
        for (MovieInteraction mi : pool) {
            if (mi.profileFavorite() && chosen.size() < MAX_ANCHORS && used.add(mi.movieId())) {
                chosen.add(toAnchor(mi, hoje, 0));
            }
        }

        // 2. Recentes (últimos 90 dias, até 6)
        List<MovieInteraction> recent = pool.stream()
                .filter(mi -> !used.contains(mi.movieId())
                        && ChronoUnit.DAYS.between(mi.lastWatchedDate(), hoje) <= 90)
                .sorted(Comparator.comparing(MovieInteraction::lastWatchedDate, Comparator.reverseOrder())
                        .thenComparing(Comparator.comparingDouble(MovieInteraction::combinedWeight).reversed()))
                .toList();
        int recentTaken = 0;
        for (MovieInteraction mi : recent) {
            if (recentTaken >= 6 || chosen.size() >= MAX_ANCHORS) break;
            if (used.add(mi.movieId())) {
                chosen.add(toAnchor(mi, hoje, 0));
                recentTaken++;
            }
        }

        // 3. Restante do diário com seleção gulosa de relevância + novidade estrutural
        List<MovieInteraction> remaining = pool.stream()
                .filter(mi -> !used.contains(mi.movieId()))
                .sorted(Comparator.comparingDouble(MovieInteraction::combinedWeight).reversed())
                .limit(120)
                .toList();
        boolean[] picked = new boolean[remaining.size()];
        while (chosen.size() < MAX_ANCHORS) {
            int bestIdx = -1;
            double bestVal = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < remaining.size(); i++) {
                if (picked[i]) continue;
                MovieInteraction cand = remaining.get(i);
                double maxSim = 0.0;
                for (Anchor a : chosen) {
                    double s = MovieFeatures.structuralSimilarity(cand.features(), a.features(), genreIdf);
                    if (s > maxSim) maxSim = s;
                }
                double novelty = 1.0 - maxSim;
                double val = cand.combinedWeight() * (0.60 + 0.40 * novelty);
                if (val > bestVal) {
                    bestVal = val;
                    bestIdx = i;
                }
            }
            if (bestIdx == -1) break;
            picked[bestIdx] = true;
            chosen.add(toAnchor(remaining.get(bestIdx), hoje, 0));
        }
        return chosen;
    }

    private static Anchor toAnchor(MovieInteraction mi, LocalDate hoje, int facetIdx) {
        boolean isRecent = ChronoUnit.DAYS.between(mi.lastWatchedDate(), hoje) <= 90;
        return new Anchor(mi.movieId(), mi.features(), mi.combinedWeight(), mi.signal(),
                isRecent, mi.profileFavorite(), mi.rewatch(), facetIdx);
    }

    /**
     * Identifica 2 a 4 facetas/clusters do gosto via farthest-first medoids sobre as âncoras.
     * Ex.: Faceta 0 = Crime/Investigação, Faceta 1 = Sci-fi reflexivo, Faceta 2 = Animação autoral.
     */
    private static List<TasteFacet> buildFacets(List<Anchor> anchors, Map<String, Double> genreIdf) {
        if (anchors.isEmpty()) return List.of();
        int targetFacets = Math.min(MAX_FACETS, Math.max(1, anchors.size() / 2));
        if (anchors.size() <= 3) targetFacets = Math.min(2, anchors.size());

        List<Anchor> medoids = new ArrayList<>(targetFacets);
        // 1º medoid: âncora mais forte
        Anchor strongest = anchors.stream()
                .max(Comparator.comparingDouble(Anchor::weight))
                .orElse(anchors.get(0));
        medoids.add(strongest);

        while (medoids.size() < targetFacets) {
            Anchor farthest = null;
            double bestScore = -1.0;
            for (Anchor cand : anchors) {
                if (medoids.contains(cand)) continue;
                double maxSim = 0.0;
                for (Anchor m : medoids) {
                    double s = MovieFeatures.structuralSimilarity(cand.features(), m.features(), genreIdf);
                    if (s > maxSim) maxSim = s;
                }
                // Só cria nova faceta se realmente for suficientemente distinta (< 0.55 de similaridade)
                if (maxSim >= 0.55) continue;
                double score = (1.0 - maxSim) * (0.5 + 0.5 * cand.weight());
                if (score > bestScore) {
                    bestScore = score;
                    farthest = cand;
                }
            }
            if (farthest == null) break;
            medoids.add(farthest);
        }

        double[] facetWeights = new double[medoids.size()];
        for (Anchor a : anchors) {
            int bestF = closestFacetIndex(a.features(), medoids, genreIdf);
            facetWeights[bestF] += a.weight();
        }
        List<TasteFacet> facets = new ArrayList<>(medoids.size());
        for (int i = 0; i < medoids.size(); i++) {
            facets.add(new TasteFacet(i, medoids.get(i), facetWeights[i]));
        }
        return facets;
    }

    private static List<Anchor> assignAnchorsToFacets(List<Anchor> anchors,
                                                      List<TasteFacet> facets,
                                                      Map<String, Double> genreIdf) {
        if (facets.isEmpty()) return anchors;
        List<Anchor> medoids = facets.stream().map(TasteFacet::medoid).toList();
        List<Anchor> out = new ArrayList<>(anchors.size());
        for (Anchor a : anchors) {
            int fIdx = closestFacetIndex(a.features(), medoids, genreIdf);
            out.add(new Anchor(a.movieId(), a.features(), a.weight(), a.signal(),
                    a.recent(), a.profileFavorite(), a.rewatch(), fIdx));
        }
        return out;
    }

    public int classifyFacet(MovieFeatures movie, Map<String, Double> genreIdf) {
        if (facets.isEmpty() || movie == null) return 0;
        int bestIdx = 0;
        double bestSim = -1.0;
        for (int i = 0; i < facets.size(); i++) {
            double sim = MovieFeatures.structuralSimilarity(movie, facets.get(i).medoid().features(), genreIdf);
            if (sim > bestSim) {
                bestSim = sim;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private static int closestFacetIndex(MovieFeatures movie, List<Anchor> medoids, Map<String, Double> genreIdf) {
        int bestIdx = 0;
        double bestSim = -1.0;
        for (int i = 0; i < medoids.size(); i++) {
            double sim = MovieFeatures.structuralSimilarity(movie, medoids.get(i).features(), genreIdf);
            if (sim > bestSim) {
                bestSim = sim;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    // ---- Consultas de afinidade (positivas E negativas) ----

    public boolean isDeclaredFavoriteDirector(Long tmdbId, String name) {
        if (declaredDirectorsByTmdbId.isEmpty() && declaredDirectorsByName.isEmpty()) return false;
        if (tmdbId != null && declaredDirectorsByTmdbId.containsKey(tmdbId)) return true;
        return name != null && declaredDirectorsByName.containsKey(MovieFeatures.normalize(name));
    }

    public boolean isDeclaredFavoriteActor(Long tmdbId, String name) {
        if (declaredActorsByTmdbId.isEmpty() && declaredActorsByName.isEmpty()) return false;
        if (tmdbId != null && declaredActorsByTmdbId.containsKey(tmdbId)) return true;
        return name != null && declaredActorsByName.containsKey(MovieFeatures.normalize(name));
    }

    private boolean isDeclaredFavoriteDirectorPreNorm(Long tmdbId, String normName) {
        if (declaredDirectorsByTmdbId.isEmpty() && declaredDirectorsByName.isEmpty()) return false;
        if (tmdbId != null && declaredDirectorsByTmdbId.containsKey(tmdbId)) return true;
        return normName != null && declaredDirectorsByName.containsKey(normName);
    }

    private boolean isDeclaredFavoriteActorPreNorm(Long tmdbId, String normName) {
        if (declaredActorsByTmdbId.isEmpty() && declaredActorsByName.isEmpty()) return false;
        if (tmdbId != null && declaredActorsByTmdbId.containsKey(tmdbId)) return true;
        return normName != null && declaredActorsByName.containsKey(normName);
    }

    /** Afinidade assinada em [-1, +1] para um diretor (combina histórico bayesiano + prior de favorito). */
    public double directorAffinity(Long directorId, Long directorTmdbId, String directorName, MovieFeatures candidate) {
        String normName = candidate != null && candidate.normalizedDirectorName() != null
                ? candidate.normalizedDirectorName()
                : (directorName == null ? null : MovieFeatures.normalize(directorName));
        EntityStats est = findDirectorStats(directorId, directorTmdbId, normName);
        boolean declared = isDeclaredFavoriteDirectorPreNorm(directorTmdbId, normName);
        double learned = est == null ? 0.0 : est.affinity(PRIOR_DIRETOR);

        double base = learned;
        if (declared) {
            double prior = 0.35;
            if (est != null && est.totalCount >= 2 && est.approvalRate() < 0.5) {
                prior *= (0.35 + est.approvalRate());
            }
            base = learned >= 0 ? Math.min(0.95, learned + prior * (1.0 - learned * 0.5)) : learned + prior * 0.5;
        }
        if (base > 0 && candidate != null) {
            base *= genreContextFactor(candidate, est);
        }
        return clamp(base, -1.0, 1.0);
    }

    /** Afinidade assinada em [-1, +1] para um ator (respeitando protagonismo e contexto de gênero). */
    public double actorAffinity(CastFeature cast, MovieFeatures candidate) {
        String normName = cast.normalizedName();
        EntityStats est = findActorStats(cast.actorId(), cast.actorTmdbId(), normName);
        boolean declared = isDeclaredFavoriteActorPreNorm(cast.actorTmdbId(), normName);
        double learned = est == null ? 0.0 : est.affinity(PRIOR_ATOR);

        double base = learned;
        if (declared) {
            double prior = 0.24;
            if (est != null && est.totalCount >= 2 && est.approvalRate() < 0.5) {
                prior *= (0.35 + est.approvalRate());
            }
            base = learned >= 0 ? Math.min(0.85, learned + prior * (1.0 - learned * 0.5)) : learned + prior * 0.4;
        }
        double roleFactor = switch (cast.role()) {
            case PROTAGONIST -> 1.0;
            case SUPPORTING -> 0.65;
            case CAMEO -> 0.25;
        };
        if (base > 0 && candidate != null) {
            base *= genreContextFactor(candidate, est);
        }
        return clamp(base * roleFactor, -1.0, 1.0);
    }

    public double keywordAffinity(String keywordName) {
        EntityStats est = keywordAffinities.get(MovieFeatures.normalize(keywordName));
        return est == null ? 0.0 : est.affinity(PRIOR_KEYWORD);
    }

    public double keywordAffinityNormalized(String normalizedKeywordName) {
        EntityStats est = keywordAffinities.get(normalizedKeywordName);
        return est == null ? 0.0 : est.affinity(PRIOR_KEYWORD);
    }

    public double genreAffinity(String genreName) {
        EntityStats est = genreAffinities.get(MovieFeatures.normalize(genreName));
        return est == null ? 0.0 : est.affinity(PRIOR_GENERO);
    }

    public double genreAffinityNormalized(String normalizedGenreName) {
        EntityStats est = genreAffinities.get(normalizedGenreName);
        return est == null ? 0.0 : est.affinity(PRIOR_GENERO);
    }

    public double genrePairAffinity(String pairKey) {
        EntityStats est = genrePairAffinities.get(pairKey);
        return est == null ? 0.0 : est.affinity(PRIOR_PAR_GENERO);
    }

    public double decadeAffinity(Integer decade) {
        if (decade == null) return 0.0;
        EntityStats est = decadeAffinities.get(decade);
        return est == null ? 0.0 : est.affinity(PRIOR_DECADA);
    }

    public double languageAffinity(String lang) {
        if (lang == null || lang.isBlank()) return 0.0;
        EntityStats est = languageAffinities.get(MovieFeatures.normalize(lang));
        return est == null ? 0.0 : est.affinity(PRIOR_IDIOMA);
    }

    public FranchiseAffinity franchiseAffinity(String franchiseKey) {
        return franchiseKey == null ? null : franchiseAffinities.get(franchiseKey);
    }

    public int positiveMoviesWithDirector(Long directorId, Long directorTmdbId, String directorName) {
        EntityStats est = findDirectorStats(directorId, directorTmdbId,
                directorName == null ? null : MovieFeatures.normalize(directorName));
        return est == null ? 0 : est.positiveCount;
    }

    public int positiveMoviesWithActor(Long actorId, Long actorTmdbId, String actorName) {
        EntityStats est = findActorStats(actorId, actorTmdbId,
                actorName == null ? null : MovieFeatures.normalize(actorName));
        return est == null ? 0 : est.positiveCount;
    }

    public Long findDirectorLocalId(Long tmdbId, String name) {
        EntityStats est = findDirectorStats(null, tmdbId, name == null ? null : MovieFeatures.normalize(name));
        return est == null ? null : est.localId;
    }

    public Long findActorLocalId(Long tmdbId, String name) {
        EntityStats est = findActorStats(null, tmdbId, name == null ? null : MovieFeatures.normalize(name));
        return est == null ? null : est.localId;
    }

    public int positiveMoviesWithGenre(String genreName) {
        EntityStats est = genreAffinities.get(MovieFeatures.normalize(genreName));
        return est == null ? 0 : est.positiveCount;
    }

    /** Top diretores com afinidade positiva (para Canal 3 de recuperação). */
    public List<EntityStats> topPositiveDirectors(int limit) {
        return directorAffinities.values().stream()
                .filter(e -> e.affinity(PRIOR_DIRETOR) > 0.15)
                .sorted(Comparator.comparingDouble((EntityStats e) -> e.affinity(PRIOR_DIRETOR)).reversed())
                .limit(limit)
                .toList();
    }

    /** Top atores com afinidade positiva (para Canal 3 de recuperação). */
    public List<EntityStats> topPositiveActors(int limit) {
        return actorAffinities.values().stream()
                .filter(e -> e.affinity(PRIOR_ATOR) > 0.15)
                .sorted(Comparator.comparingDouble((EntityStats e) -> e.affinity(PRIOR_ATOR)).reversed())
                .limit(limit)
                .toList();
    }

    /** Top keywords temáticas com afinidade positiva (para Canal 2 de recuperação indexada). */
    public List<EntityStats> topPositiveKeywords(int limit) {
        return keywordAffinities.values().stream()
                .filter(e -> e.affinity(PRIOR_KEYWORD) > 0.15)
                .sorted(Comparator.comparingDouble((EntityStats e) -> e.affinity(PRIOR_KEYWORD)).reversed())
                .limit(limit)
                .toList();
    }

    /** Franquias em progresso positivo (FAN ou SINGLE_POSITIVE). */
    public List<FranchiseAffinity> activePositiveFranchises() {
        return franchiseAffinities.values().stream()
                .filter(f -> f.status() == FranchiseStatus.FAN || f.status() == FranchiseStatus.SINGLE_POSITIVE)
                .sorted(Comparator.comparingDouble(FranchiseAffinity::meanSignal).reversed())
                .toList();
    }

    /** Verifica se o usuário já assistiu algum filme positivo deste diretor (para detecção de serendipidade). */
    public boolean hasSeenDirector(Long directorId, Long directorTmdbId, String directorName) {
        EntityStats est = findDirectorStats(directorId, directorTmdbId,
                directorName == null ? null : MovieFeatures.normalize(directorName));
        return est != null && est.totalCount > 0;
    }

    public boolean hasSeenActor(Long actorId, Long actorTmdbId, String actorName) {
        EntityStats est = findActorStats(actorId, actorTmdbId,
                actorName == null ? null : MovieFeatures.normalize(actorName));
        return est != null && est.totalCount > 0;
    }

    public boolean hasSeenDirectorPreNorm(Long directorId, Long directorTmdbId, String normName) {
        EntityStats est = findDirectorStats(directorId, directorTmdbId, normName);
        return est != null && est.totalCount > 0;
    }

    public boolean hasSeenActorPreNorm(Long actorId, Long actorTmdbId, String normName) {
        EntityStats est = findActorStats(actorId, actorTmdbId, normName);
        return est != null && est.totalCount > 0;
    }

    private EntityStats findDirectorStats(Long localId, Long tmdbId, String normName) {
        if (tmdbId != null) {
            EntityStats e = directorByTmdbId.get(tmdbId);
            if (e != null) return e;
        }
        if (localId != null) {
            EntityStats e = directorByLocalId.get(localId);
            if (e != null) return e;
        }
        if (normName != null && !normName.isEmpty()) {
            return directorByNormName.get(normName);
        }
        return null;
    }

    private EntityStats findActorStats(Long localId, Long tmdbId, String normName) {
        if (tmdbId != null) {
            EntityStats e = actorByTmdbId.get(tmdbId);
            if (e != null) return e;
        }
        if (localId != null) {
            EntityStats e = actorByLocalId.get(localId);
            if (e != null) return e;
        }
        if (normName != null && !normName.isEmpty()) {
            return actorByNormName.get(normName);
        }
        return null;
    }

    private double genreContextFactor(MovieFeatures candidate, EntityStats est) {
        List<IdName> genres = candidate.genres();
        if (genres.isEmpty()) return 1.0;
        final Map<String, Double> ref;
        final double maxRef;
        if (est != null && !est.positiveGenres.isEmpty()) {
            ref = est.positiveGenres;
            maxRef = est.maxPositiveGenreWeight();
        } else {
            ref = userPositiveGenres;
            maxRef = maxUserPositiveGenre;
        }
        if (maxRef <= 0.0 || ref.isEmpty()) return 1.0;

        double sum = 0.0;
        double best = 0.0;
        int n = genres.size();
        for (int i = 0; i < n; i++) {
            Double w = ref.get(genres.get(i).normalizedName());
            double al = w == null ? 0.0 : (w / maxRef);
            sum += al;
            if (al > best) best = al;
        }
        double avg = sum / n;
        double aligned = 0.6 * best + 0.4 * avg;
        return 0.40 + 0.60 * Math.min(1.0, aligned);
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private static final class FranchiseAccumulator {
        final Long id;
        final String name;
        int watchedCount;
        int positiveCount;
        int negativeCount;
        double signalSum;
        LocalDate latestReleaseDate;
        final List<Long> positiveMovieIds = new ArrayList<>();
        final List<String> positiveTitles = new ArrayList<>();

        FranchiseAccumulator(Long id, String name) {
            this.id = id;
            this.name = name;
        }

        FranchiseAffinity build() {
            double mean = watchedCount == 0 ? 0.0 : signalSum / watchedCount;
            int judged = positiveCount + negativeCount;
            double approval = judged == 0 ? 0.5 : (double) positiveCount / judged;
            FranchiseStatus status;
            if (watchedCount >= 2 && mean >= 0.32 && approval >= 0.65) {
                status = FranchiseStatus.FAN;
            } else if (watchedCount == 1 && positiveCount == 1 && mean >= 0.35) {
                status = FranchiseStatus.SINGLE_POSITIVE;
            } else if (negativeCount >= 1 && mean <= -0.22) {
                status = FranchiseStatus.REJECTED;
            } else if (watchedCount >= 2 && positiveCount >= 1 && negativeCount >= 1) {
                status = FranchiseStatus.SELECTIVE;
            } else {
                status = FranchiseStatus.NEUTRAL;
            }
            return new FranchiseAffinity(id, name, watchedCount, positiveCount, negativeCount,
                    mean, approval, latestReleaseDate, status, List.copyOf(positiveMovieIds), List.copyOf(positiveTitles));
        }
    }

    // ---- Getters ----

    public Long userId() { return userId; }
    public double userMeanRating() { return userMeanRating; }
    public double userStdRating() { return userStdRating; }
    public int ratedMoviesCount() { return ratedMoviesCount; }
    public int positiveMoviesCount() { return positiveMoviesCount; }
    public int distinctWatchedCount() { return distinctWatchedCount; }
    public Set<Long> seenMovieIds() { return seenMovieIds; }
    public Set<Long> watchlistMovieIds() { return watchlistMovieIds; }
    public Set<Long> dismissedMovieIds() { return dismissedMovieIds; }
    public Set<Long> profileFavoriteFilmIds() { return profileFavoriteFilmIds; }
    public Preferencias quizPreferences() { return quizPreferences; }
    public Map<Long, MovieInteraction> interactionsByMovie() { return interactionsByMovie; }
    public Map<Long, NivelSinal> explanationSignals() { return explanationSignals; }
    public List<Anchor> positiveAnchors() { return positiveAnchors; }
    public List<MovieInteraction> rejectedAnchors() { return rejectedAnchors; }
    public List<MovieFeatures> dismissedAnchors() { return dismissedAnchors; }
    public List<TasteFacet> facets() { return facets; }
    public Map<String, FavoritePersonSignal> declaredDirectorsByName() { return declaredDirectorsByName; }
    public Map<String, FavoritePersonSignal> declaredActorsByName() { return declaredActorsByName; }
    public Map<String, EntityStats> genreAffinities() { return genreAffinities; }
    public Map<String, EntityStats> keywordAffinities() { return keywordAffinities; }
}

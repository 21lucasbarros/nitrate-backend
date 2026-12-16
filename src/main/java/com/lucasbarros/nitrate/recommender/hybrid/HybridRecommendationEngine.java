package com.lucasbarros.nitrate.recommender.hybrid;

import com.lucasbarros.nitrate.recommender.PersonAffinityProfile;
import com.lucasbarros.nitrate.recommender.RecommendationExplainer;
import com.lucasbarros.nitrate.recommender.RecommendationExplainer.Contexto;
import com.lucasbarros.nitrate.recommender.RecommendationResult;
import com.lucasbarros.nitrate.recommender.hybrid.HybridScorer.ScoredCandidate;
import com.lucasbarros.nitrate.recommender.hybrid.UserHistoryInput.ReviewSignal;
import com.lucasbarros.nitrate.taste.TasteMatcher;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Orquestrador puro da arquitetura híbrida de recomendação em 4 estágios:
 * Estágio 0 (UserTasteProfile) -> Estágio 1 (CandidateSource multi-canal)
 * -> Estágio 2 (HybridScorer) -> Estágio 3 (MultiFacetMmrDiversifier + RecommendationExplainer).
 */
public class HybridRecommendationEngine {

    public static final int DEFAULT_MAX_CANDIDATES = 450;

    private final HybridScorer scorer;
    private final MultiFacetMmrDiversifier diversifier;
    private final RecommendationExplainer explainer;

    public HybridRecommendationEngine(TasteMatcher tasteMatcher) {
        this(new HybridScorer(tasteMatcher), new MultiFacetMmrDiversifier(), new RecommendationExplainer());
    }

    public HybridRecommendationEngine(HybridScorer scorer,
                                      MultiFacetMmrDiversifier diversifier,
                                      RecommendationExplainer explainer) {
        this.scorer = scorer;
        this.diversifier = diversifier;
        this.explainer = explainer;
    }

    public List<RecommendationResult> recommend(UserHistoryInput input,
                                                CandidateSource source,
                                                int limit,
                                                Long ignoreUserId) {
        return recommend(input, source, limit, ignoreUserId, LocalDate.now());
    }

    public List<RecommendationResult> recommend(UserHistoryInput input,
                                                CandidateSource source,
                                                int limit,
                                                Long ignoreUserId,
                                                LocalDate hoje) {
        if (limit <= 0 || input == null || source == null) return List.of();

        // Coleta apenas os IDs do histórico do próprio usuário para montar o perfil (ZERO full-catalog load)
        Set<Long> historyIds = new LinkedHashSet<>();
        if (input.reviews() != null) {
            for (ReviewSignal r : input.reviews()) {
                if (r.movieId() != null) historyIds.add(r.movieId());
            }
        }
        if (input.favoriteFilmIds() != null) historyIds.addAll(input.favoriteFilmIds());
        if (input.watchlistMovieIds() != null) historyIds.addAll(input.watchlistMovieIds());
        if (input.dismissedMovieIds() != null) historyIds.addAll(input.dismissedMovieIds());
        if (input.quizSeedMovieIds() != null) historyIds.addAll(input.quizSeedMovieIds());

        Map<Long, MovieFeatures> historyMovies = historyIds.isEmpty()
                ? Map.of()
                : source.loadMovieFeatures(historyIds);
        Map<String, Double> genreIdf = source.genreIdf();

        // Estágio 0: Perfil cinematográfico completo
        UserTasteProfile profile = UserTasteProfile.build(input, historyMovies, genreIdf, hoje);

        boolean hasSignals = !profile.positiveAnchors().isEmpty()
                || !profile.declaredDirectorsByName().isEmpty()
                || !profile.declaredActorsByName().isEmpty()
                || (profile.quizPreferences() != null && !profile.quizPreferences().vazia());
        if (!hasSignals) return List.of();

        // Exclusões: tudo já visto + dispensados (watchlist fica fora para não repetir a seção Watchlist da home)
        Set<Long> excluded = new HashSet<>(profile.seenMovieIds());
        excluded.addAll(profile.dismissedMovieIds());
        excluded.addAll(profile.watchlistMovieIds());

        // Estágio 1: Recuperação multi-canal limitada
        CandidatePool pool = source.retrieve(profile, excluded, ignoreUserId, DEFAULT_MAX_CANDIDATES);
        if (pool.candidates().isEmpty()) return List.of();

        // Estágio 2: Scoring híbrido calibrado + corte de qualidade
        List<ScoredCandidate> scored = scorer.scoreAll(profile, pool);
        if (scored.isEmpty()) return List.of();

        // Estágio 3: Re-ranking MMR Multi-Faceta + Serendipidade Controlada
        List<ScoredCandidate> selected = diversifier.select(scored, profile, pool.genreIdf(), limit);

        // Conversão e explicação natural (honesta e variada)
        List<RecommendationResult> results = new ArrayList<>(selected.size());
        Map<Long, String> quizMotifs = new HashMap<>();
        for (ScoredCandidate sc : selected) {
            results.add(sc.toRecommendationResult());
            if (sc.quizMotif() != null && sc.movie().id() != null) {
                quizMotifs.put(sc.movie().id(), sc.quizMotif());
            }
        }
        Contexto ctx = new Contexto(
                profile.explanationSignals(),
                PersonAffinityProfile.VAZIO,
                quizMotifs,
                profile
        );
        return explainer.explicar(results, ctx);
    }
}

package com.lucasbarros.nitrate.recommender.hybrid;

import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.RoleType;
import com.lucasbarros.nitrate.recommender.hybrid.CandidatePool.AnchorHit;
import com.lucasbarros.nitrate.recommender.hybrid.CandidatePool.SocialHit;
import com.lucasbarros.nitrate.recommender.hybrid.MovieFeatures.CastFeature;
import com.lucasbarros.nitrate.recommender.hybrid.MovieFeatures.IdName;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile.Anchor;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile.EntityStats;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile.FranchiseAffinity;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile.MovieInteraction;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Implementação em memória de CandidateSource para testes unitários, avaliação offline
 * (RecommendationEvaluator) e benchmarks comparativos (v1 vs v2 vs v3).
 *
 * Diferente do MovieGraph legado, NUNCA gera arestas de gênero para o catálogo inteiro:
 * recupera candidatos apenas via canais esparsos e limitados (CF centralizado por usuário,
 * criadores, elenco relevante, franquias em ordem cronológica, keywords raras, pares de gênero
 * e vizinhos de gosto).
 */
public class InMemoryCandidateSource implements CandidateSource {

    private static final double RARE_GENRE_FRACTION = 0.05;
    private static final double MIN_GENRE_IDF = 0.20;
    private static final int MIN_COMMON_CF = 2;
    private static final double CF_SHRINKAGE = 2.0;
    private static final int TOP_PER_CREATOR = 15;
    private static final int TOP_PER_CHANNEL = 120;

    /** Avaliação de um usuário para CF calibrado (nota centralizada ou curtida). */
    public record UserRatingEntry(Long userId, Long movieId, double centeredSignal) {}

    private final Map<Long, MovieFeatures> byId = new HashMap<>();
    private final Map<String, List<MovieFeatures>> byDirector = new HashMap<>();
    private final Map<String, List<MovieFeatures>> byActor = new HashMap<>();
    private final Map<String, List<MovieFeatures>> byFranchise = new HashMap<>();
    private final Map<String, List<MovieFeatures>> byKeyword = new HashMap<>();
    private final Map<String, List<MovieFeatures>> byGenrePair = new HashMap<>();
    private final Map<String, List<MovieFeatures>> byGenre = new HashMap<>();
    private final Map<String, Double> genreIdfMap = new HashMap<>();

    // Estruturas colaborativas com notas centralizadas (não apenas binário!)
    private final Map<Long, Map<Long, Double>> ratingsByMovie = new HashMap<>();
    private final Map<Long, Map<Long, Double>> ratingsByUser = new HashMap<>();
    private final Map<Long, Double> movieNormSq = new HashMap<>();
    private final Map<Long, Integer> likeCountByMovie = new HashMap<>();

    public InMemoryCandidateSource(List<Movie> movies) {
        this(movies, List.of());
    }

    public InMemoryCandidateSource(List<Movie> movies, Collection<UserRatingEntry> ratingEntries) {
        Map<Long, List<Double>> rawRatingsByMovie = new HashMap<>();
        for (UserRatingEntry e : ratingEntries) {
            if (e.userId() == null || e.movieId() == null) continue;
            ratingsByMovie.computeIfAbsent(e.movieId(), k -> new HashMap<>()).put(e.userId(), e.centeredSignal());
            ratingsByUser.computeIfAbsent(e.userId(), k -> new HashMap<>()).put(e.movieId(), e.centeredSignal());
            if (e.centeredSignal() > 0) {
                likeCountByMovie.merge(e.movieId(), 1, Integer::sum);
                rawRatingsByMovie.computeIfAbsent(e.movieId(), k -> new ArrayList<>()).add(e.centeredSignal());
            }
        }
        for (Map.Entry<Long, Map<Long, Double>> entry : ratingsByMovie.entrySet()) {
            double normSq = 0.0;
            for (double v : entry.getValue().values()) normSq += v * v;
            movieNormSq.put(entry.getKey(), normSq);
        }

        for (Movie m : movies) {
            if (m == null || m.getId() == null) continue;
            int likes = likeCountByMovie.getOrDefault(m.getId(), 0);
            MovieFeatures mf = MovieFeatures.fromMovie(m, likes, null, 0);
            byId.put(mf.id(), mf);

            String dKey = mf.directorCanonicalKey();
            if (dKey != null) byDirector.computeIfAbsent(dKey, k -> new ArrayList<>()).add(mf);
            if (mf.directorName() != null) {
                String nameKey = "name:" + MovieFeatures.normalize(mf.directorName());
                if (!nameKey.equals(dKey)) byDirector.computeIfAbsent(nameKey, k -> new ArrayList<>()).add(mf);
            }

            for (CastFeature c : mf.cast()) {
                if (c.role() == RoleType.CAMEO) continue;
                byActor.computeIfAbsent(c.canonicalKey(), k -> new ArrayList<>()).add(mf);
                String nameKey = "name:" + MovieFeatures.normalize(c.actorName());
                if (!nameKey.equals(c.canonicalKey())) byActor.computeIfAbsent(nameKey, k -> new ArrayList<>()).add(mf);
            }

            String fKey = mf.franchiseKey();
            if (fKey != null) byFranchise.computeIfAbsent(fKey, k -> new ArrayList<>()).add(mf);

            for (IdName kw : mf.keywords()) {
                byKeyword.computeIfAbsent(MovieFeatures.normalize(kw.name()), k -> new ArrayList<>()).add(mf);
            }
            for (String pair : mf.genrePairs()) {
                byGenrePair.computeIfAbsent(pair, k -> new ArrayList<>()).add(mf);
            }
            for (IdName g : mf.genres()) {
                byGenre.computeIfAbsent(MovieFeatures.normalize(g.name()), k -> new ArrayList<>()).add(mf);
            }
        }

        // Pré-ordena listas invertidas por qualidade bayesiana (para pegar apenas top-K sem scan completo!)
        Comparator<MovieFeatures> byQualityDesc = Comparator.comparingDouble(MovieFeatures::bayesianQuality).reversed()
                .thenComparing(MovieFeatures::id);
        byDirector.values().forEach(l -> l.sort(byQualityDesc));
        byActor.values().forEach(l -> l.sort(byQualityDesc));
        byKeyword.values().forEach(l -> l.sort(byQualityDesc));
        byGenrePair.values().forEach(l -> l.sort(byQualityDesc));
        byGenre.values().forEach(l -> l.sort(byQualityDesc));
        // Franquias ordenadas cronologicamente
        byFranchise.values().forEach(l -> l.sort(Comparator.comparing(MovieFeatures::releaseDate,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(MovieFeatures::releaseYear, Comparator.nullsLast(Comparator.naturalOrder()))));

        int total = Math.max(1, byId.size());
        for (Map.Entry<String, List<MovieFeatures>> e : byGenre.entrySet()) {
            double frac = (double) e.getValue().size() / total;
            double idf = Math.log(1.0 / frac) / Math.log(1.0 / RARE_GENRE_FRACTION);
            genreIdfMap.put(e.getKey(), Math.max(MIN_GENRE_IDF, Math.min(1.0, idf)));
        }
    }

    /** Constrói a partir de mapas de curtidas binárias (compatível com os testes existentes). */
    public static InMemoryCandidateSource fromLikesMap(List<Movie> movies,
                                                       Map<Long, ? extends Collection<Long>> likesByUser) {
        List<UserRatingEntry> entries = new ArrayList<>();
        if (likesByUser != null) {
            for (Map.Entry<Long, ? extends Collection<Long>> e : likesByUser.entrySet()) {
                for (Long mId : new HashSet<>(e.getValue())) {
                    entries.add(new UserRatingEntry(e.getKey(), mId, 0.8));
                }
            }
        }
        return new InMemoryCandidateSource(movies, entries);
    }

    @Override
    public Map<Long, MovieFeatures> loadMovieFeatures(Collection<Long> movieIds) {
        Map<Long, MovieFeatures> result = new HashMap<>(movieIds.size());
        for (Long id : movieIds) {
            MovieFeatures mf = byId.get(id);
            if (mf != null) result.put(id, mf);
        }
        return result;
    }

    @Override
    public Map<String, Double> genreIdf() {
        return genreIdfMap;
    }

    @Override
    public CandidatePool retrieve(UserTasteProfile profile,
                                  Set<Long> excludedIds,
                                  Long ignoreUserId,
                                  int maxCandidates) {
        Map<Long, MovieFeatures> candidates = new LinkedHashMap<>();
        Map<Long, List<AnchorHit>> cfHits = new HashMap<>();
        Map<Long, List<AnchorHit>> contentHits = new HashMap<>();
        Map<Long, SocialHit> socialHits = new HashMap<>();
        Map<Long, Integer> franchiseSteps = new HashMap<>();
        Map<Long, Double> negCfSim = new HashMap<>();
        Map<Long, Double> negDismissedSim = new HashMap<>();

        // Canal 1: CF Item-Item (Adjusted Cosine com shrinkage sobre âncoras positivas)
        for (Anchor anchor : profile.positiveAnchors()) {
            Map<Long, AnchorHit> hits = computeCfNeighbors(anchor.movieId(), excludedIds, ignoreUserId, 25);
            for (Map.Entry<Long, AnchorHit> e : hits.entrySet()) {
                MovieFeatures mf = byId.get(e.getKey());
                if (mf == null || !mf.jaEstreou()) continue;
                candidates.putIfAbsent(mf.id(), mf);
                cfHits.computeIfAbsent(mf.id(), k -> new ArrayList<>()).add(e.getValue());
            }
        }

        // Canal 3: Criadores (diretores com maior afinidade + favoritos declarados)
        Set<String> dirKeys = new HashSet<>();
        for (EntityStats est : profile.topPositiveDirectors(8)) {
            if (est.tmdbId() != null) dirKeys.add("tmdb:" + est.tmdbId());
            if (est.localId() != null) dirKeys.add("id:" + est.localId());
            if (est.displayName() != null) dirKeys.add("name:" + MovieFeatures.normalize(est.displayName()));
        }
        profile.declaredDirectorsByName().values().forEach(fp -> {
            dirKeys.add(fp.canonicalKey());
            dirKeys.add("name:" + MovieFeatures.normalize(fp.name()));
        });
        for (String dk : dirKeys) {
            List<MovieFeatures> list = byDirector.get(dk);
            if (list == null) continue;
            int added = 0;
            for (MovieFeatures mf : list) {
                if (added >= TOP_PER_CREATOR) break;
                if (excludedIds.contains(mf.id()) || !mf.jaEstreou()) continue;
                candidates.putIfAbsent(mf.id(), mf);
                added++;
            }
        }

        // Canal 3b: Atores com maior afinidade + favoritos declarados (limitado para evitar bolha)
        Set<String> actKeys = new HashSet<>();
        for (EntityStats est : profile.topPositiveActors(8)) {
            if (est.tmdbId() != null) actKeys.add("tmdb:" + est.tmdbId());
            if (est.localId() != null) actKeys.add("id:" + est.localId());
            if (est.displayName() != null) actKeys.add("name:" + MovieFeatures.normalize(est.displayName()));
        }
        profile.declaredActorsByName().values().forEach(fp -> {
            actKeys.add(fp.canonicalKey());
            actKeys.add("name:" + MovieFeatures.normalize(fp.name()));
        });
        for (String ak : actKeys) {
            List<MovieFeatures> list = byActor.get(ak);
            if (list == null) continue;
            int added = 0;
            for (MovieFeatures mf : list) {
                if (added >= TOP_PER_CREATOR) break;
                if (excludedIds.contains(mf.id()) || !mf.jaEstreou()) continue;
                candidates.putIfAbsent(mf.id(), mf);
                added++;
            }
        }

        // Canal 4: Franquias em progresso positivo (apenas os próximos 2 capítulos cronológicos!)
        for (FranchiseAffinity fa : profile.activePositiveFranchises()) {
            String fKey = fa.franchiseId() != null
                    ? "id:" + fa.franchiseId()
                    : "name:" + MovieFeatures.normalize(fa.franchiseName());
            List<MovieFeatures> saga = byFranchise.get(fKey);
            if (saga == null) continue;
            int step = 0;
            for (MovieFeatures mf : saga) {
                if (excludedIds.contains(mf.id()) || !mf.jaEstreou()) continue;
                step++;
                if (step > 2) break;
                candidates.putIfAbsent(mf.id(), mf);
                franchiseSteps.put(mf.id(), step);
            }
        }

        // Canal 2: Conteúdo rico — keywords raras + pares de gênero de maior afinidade (limitado, SEM scan de Drama!)
        int kwBudget = 0;
        for (EntityStats kw : profile.topPositiveKeywords(10)) {
            List<MovieFeatures> list = byKeyword.get(MovieFeatures.normalize(kw.displayName()));
            if (list == null) continue;
            int taken = 0;
            for (MovieFeatures mf : list) {
                if (taken >= 15 || kwBudget >= TOP_PER_CHANNEL) break;
                if (excludedIds.contains(mf.id()) || !mf.jaEstreou()) continue;
                candidates.putIfAbsent(mf.id(), mf);
                taken++;
                kwBudget++;
            }
        }

        // Top pares de gênero positivos das âncoras (muito mais específicos que gêneros isolados!)
        Map<String, Double> pairWeights = new HashMap<>();
        for (Anchor a : profile.positiveAnchors()) {
            for (String p : a.features().genrePairs()) {
                pairWeights.merge(p, a.weight(), Double::sum);
            }
        }
        List<String> topPairs = pairWeights.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(8)
                .map(Map.Entry::getKey)
                .toList();
        int pairBudget = 0;
        for (String pair : topPairs) {
            List<MovieFeatures> list = byGenrePair.get(pair);
            if (list == null) continue;
            int taken = 0;
            for (MovieFeatures mf : list) {
                if (taken >= 18 || pairBudget >= TOP_PER_CHANNEL) break;
                if (excludedIds.contains(mf.id()) || !mf.jaEstreou()) continue;
                candidates.putIfAbsent(mf.id(), mf);
                taken++;
                pairBudget++;
            }
        }

        // Fallback leve por gêneros top (apenas Top-20 por qualidade de até 4 gêneros positivos, NUNCA full-scan!)
        if (candidates.size() < 40) {
            List<String> topGenres = profile.genreAffinities().entrySet().stream()
                    .filter(e -> e.getValue().affinity(3.5) > 0.05)
                    .sorted(Comparator.comparingDouble((Map.Entry<String, EntityStats> e) ->
                            e.getValue().affinity(3.5) * genreIdfMap.getOrDefault(e.getKey(), 0.5)).reversed())
                    .limit(4)
                    .map(Map.Entry::getKey)
                    .toList();
            for (String g : topGenres) {
                List<MovieFeatures> list = byGenre.get(g);
                if (list == null) continue;
                int taken = 0;
                for (MovieFeatures mf : list) {
                    if (taken >= 20) break;
                    if (excludedIds.contains(mf.id()) || !mf.jaEstreou()) continue;
                    candidates.putIfAbsent(mf.id(), mf);
                    taken++;
                }
            }
        }

        // Canal 5: Vizinhos de gosto (usuários com alta sobreposição positiva no histórico)
        computeSocialChannel(profile, excludedIds, ignoreUserId, candidates, socialHits);

        // Calcula similaridade de conteúdo dos candidatos recuperados contra as âncoras (rápido: <=450 x <=24)
        for (MovieFeatures cand : candidates.values()) {
            List<AnchorHit> hits = new ArrayList<>();
            for (Anchor a : profile.positiveAnchors()) {
                double sim = MovieFeatures.structuralSimilarity(cand, a.features(), genreIdfMap);
                if (sim >= 0.14) {
                    hits.add(new AnchorHit(a.movieId(), sim, 1));
                }
            }
            if (!hits.isEmpty()) contentHits.put(cand.id(), hits);
        }

        // Sinais negativos CF apenas para os candidatos que sobreviveram (ZERO alocação desperdiçada!)
        for (MovieInteraction rej : profile.rejectedAnchors()) {
            Map<Long, AnchorHit> rejCf = computeCfNeighbors(rej.movieId(), Set.of(), ignoreUserId, 40);
            for (Map.Entry<Long, AnchorHit> e : rejCf.entrySet()) {
                if (candidates.containsKey(e.getKey())) {
                    negCfSim.merge(e.getKey(), e.getValue().similarity() * rej.combinedWeight(), Double::sum);
                }
            }
        }
        for (MovieFeatures dis : profile.dismissedAnchors()) {
            Map<Long, AnchorHit> disCf = computeCfNeighbors(dis.id(), Set.of(), ignoreUserId, 30);
            for (Map.Entry<Long, AnchorHit> e : disCf.entrySet()) {
                if (candidates.containsKey(e.getKey())) {
                    negDismissedSim.merge(e.getKey(), e.getValue().similarity() * 0.6, Double::sum);
                }
            }
        }

        return new CandidatePool(
                candidates,
                cfHits,
                contentHits,
                socialHits,
                franchiseSteps,
                negCfSim,
                negDismissedSim,
                likeCountByMovie,
                ratingsByUser.size(),
                genreIdfMap
        );
    }

    private Map<Long, AnchorHit> computeCfNeighbors(Long sourceMovieId,
                                                    Set<Long> excludedIds,
                                                    Long ignoreUserId,
                                                    int limit) {
        Map<Long, Double> sourceUsers = ratingsByMovie.get(sourceMovieId);
        if (sourceUsers == null || sourceUsers.isEmpty()) return Map.of();

        double normA = movieNormSq.getOrDefault(sourceMovieId, 0.0);
        if (ignoreUserId != null && sourceUsers.containsKey(ignoreUserId)) {
            double v = sourceUsers.get(ignoreUserId);
            normA -= v * v;
        }
        if (normA <= 0.0) return Map.of();

        Map<Long, Double> dotByCand = new HashMap<>();
        Map<Long, Integer> commonByCand = new HashMap<>();

        for (Map.Entry<Long, Double> uEntry : sourceUsers.entrySet()) {
            Long uid = uEntry.getKey();
            if (ignoreUserId != null && uid.equals(ignoreUserId)) continue;
            double sA = uEntry.getValue();
            if (sA <= 0) continue; // âncora positiva: co-curtidas
            Map<Long, Double> userRatings = ratingsByUser.get(uid);
            if (userRatings == null) continue;
            for (Map.Entry<Long, Double> mEntry : userRatings.entrySet()) {
                Long candId = mEntry.getKey();
                if (candId.equals(sourceMovieId) || excludedIds.contains(candId)) continue;
                double sB = mEntry.getValue();
                if (sB <= 0) continue;
                dotByCand.merge(candId, sA * sB, Double::sum);
                commonByCand.merge(candId, 1, Integer::sum);
            }
        }

        List<Map.Entry<Long, AnchorHit>> scored = new ArrayList<>();
        for (Map.Entry<Long, Double> e : dotByCand.entrySet()) {
            Long candId = e.getKey();
            int common = commonByCand.getOrDefault(candId, 0);
            if (common < MIN_COMMON_CF) continue;
            double normB = movieNormSq.getOrDefault(candId, 0.0);
            if (ignoreUserId != null) {
                Map<Long, Double> bUsers = ratingsByMovie.get(candId);
                if (bUsers != null && bUsers.containsKey(ignoreUserId)) {
                    double v = bUsers.get(ignoreUserId);
                    normB -= v * v;
                }
            }
            if (normB <= 0.0) continue;
            double cosine = e.getValue() / Math.sqrt(normA * normB);
            double shrinkage = common / (common + CF_SHRINKAGE);
            double sim = Math.min(1.0, cosine * 2.4) * shrinkage;
            if (sim > 0.02) {
                scored.add(Map.entry(candId, new AnchorHit(sourceMovieId, sim, common)));
            }
        }
        scored.sort(Comparator.comparingDouble((Map.Entry<Long, AnchorHit> e) -> e.getValue().similarity()).reversed());
        Map<Long, AnchorHit> top = new LinkedHashMap<>();
        for (int i = 0; i < Math.min(limit, scored.size()); i++) {
            top.put(scored.get(i).getKey(), scored.get(i).getValue());
        }
        return top;
    }

    private void computeSocialChannel(UserTasteProfile profile,
                                      Set<Long> excludedIds,
                                      Long ignoreUserId,
                                      Map<Long, MovieFeatures> candidates,
                                      Map<Long, SocialHit> socialHits) {
        if (ratingsByUser.size() < 3 || profile.positiveAnchors().isEmpty()) return;

        Map<Long, Double> userDot = new HashMap<>();
        Map<Long, Integer> userOverlap = new HashMap<>();
        for (Anchor a : profile.positiveAnchors()) {
            Map<Long, Double> users = ratingsByMovie.get(a.movieId());
            if (users == null) continue;
            for (Map.Entry<Long, Double> u : users.entrySet()) {
                Long uid = u.getKey();
                if (ignoreUserId != null && uid.equals(ignoreUserId)) continue;
                if (profile.userId() != null && uid.equals(profile.userId())) continue;
                if (u.getValue() <= 0) continue;
                userDot.merge(uid, a.signal() * u.getValue(), Double::sum);
                userOverlap.merge(uid, 1, Integer::sum);
            }
        }

        List<Map.Entry<Long, Double>> topNeighbors = userOverlap.entrySet().stream()
                .filter(e -> e.getValue() >= 3)
                .map(e -> {
                    Long uid = e.getKey();
                    int overlap = e.getValue();
                    double sim = (userDot.getOrDefault(uid, 0.0) / overlap) * (overlap / (overlap + 3.0));
                    return Map.entry(uid, sim);
                })
                .filter(e -> e.getValue() > 0.15)
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .limit(12)
                .toList();

        if (topNeighbors.isEmpty()) return;

        Map<Long, Double> candSum = new HashMap<>();
        Map<Long, Integer> candCount = new HashMap<>();
        for (Map.Entry<Long, Double> n : topNeighbors) {
            Map<Long, Double> neighborRatings = ratingsByUser.get(n.getKey());
            if (neighborRatings == null) continue;
            for (Map.Entry<Long, Double> r : neighborRatings.entrySet()) {
                if (r.getValue() < 0.55 || excludedIds.contains(r.getKey())) continue;
                candSum.merge(r.getKey(), n.getValue() * r.getValue(), Double::sum);
                candCount.merge(r.getKey(), 1, Integer::sum);
            }
        }

        candSum.entrySet().stream()
                .filter(e -> candCount.getOrDefault(e.getKey(), 0) >= 2)
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .limit(45)
                .forEach(e -> {
                    MovieFeatures mf = byId.get(e.getKey());
                    if (mf == null || !mf.jaEstreou()) return;
                    candidates.putIfAbsent(mf.id(), mf);
                    int cnt = candCount.get(mf.id());
                    double score = 1.0 - Math.exp(-0.9 * e.getValue());
                    socialHits.put(mf.id(), new SocialHit(score, cnt));
                });
    }
}

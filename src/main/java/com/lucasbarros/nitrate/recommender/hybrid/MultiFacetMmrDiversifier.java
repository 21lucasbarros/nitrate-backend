package com.lucasbarros.nitrate.recommender.hybrid;

import com.lucasbarros.nitrate.entities.RoleType;
import com.lucasbarros.nitrate.recommender.hybrid.HybridScorer.ScoredCandidate;
import com.lucasbarros.nitrate.recommender.hybrid.MovieFeatures.CastFeature;
import com.lucasbarros.nitrate.recommender.hybrid.MovieFeatures.IdName;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Estágio 3: Diversificação MMR Multi-Faceta + Serendipidade Controlada.
 *
 * Evolui o MmrDiversifier acrescentando:
 * 1. Cobertura marginal de facetas do gosto (evita que 1 única fase do histórico ocupe os 12 cards);
 * 2. Amortecimento gradual de concentração por diretor, ator principal, franquia, gênero, década e dupla diretor+ator;
 * 3. 1 a 2 vagas de serendipidade controlada (nas posições #5..#12) para descobertas de alta afinidade
 *    latente fora dos diretores/atores já batidos pelo usuário.
 */
public class MultiFacetMmrDiversifier {

    public record Config(
            double lambda,
            double pesoMaxRedundancia,
            double bonusCoberturaFaceta,
            double bonusSerendipidade,
            int maxSerendipidadeSlots,
            int limiteAtorPrincipal,
            int limiteDiretor,
            int limiteFranquia,
            int limiteGenero,
            double amortecimentoAtor,
            double amortecimentoDiretor,
            double amortecimentoFranquia,
            double amortecimentoGenero,
            double amortecimentoDupla
    ) {
        public static final Config PADRAO = new Config(
                0.70, // relevância vs. diversidade
                0.65, // 65% max-sim + 35% mean-sim
                0.14, // bônus marginal para cobrir facetas ainda não representadas
                0.10, // empurrão sutil para serendipidade controlada nas posições intermediárias/finais
                2,    // até 2 slots de serendipidade numa lista de 12
                2,    // máximo suave por ator principal
                2,    // máximo suave por diretor
                2,    // máximo suave por franquia
                5,    // máximo suave por gênero
                0.42, // amortecimento por excesso de ator principal
                0.42, // amortecimento por excesso de diretor
                0.40, // amortecimento por excesso de franquia
                0.90, // amortecimento suave por concentração de gênero
                0.68  // amortecimento por repetição da mesma dupla diretor+ator
        );
    }

    private final Config config;

    public MultiFacetMmrDiversifier() {
        this(Config.PADRAO);
    }

    public MultiFacetMmrDiversifier(Config config) {
        this.config = config;
    }

    public List<ScoredCandidate> select(List<ScoredCandidate> ranked,
                                        UserTasteProfile profile,
                                        Map<String, Double> genreIdf,
                                        int limit) {
        if (limit <= 0 || ranked == null || ranked.isEmpty()) return List.of();

        int maxPool = Math.max(limit * 8, 96);
        List<ScoredCandidate> pool = new ArrayList<>(Math.min(ranked.size(), maxPool));
        Set<Long> seen = new HashSet<>();
        double maxScore = 0.0;
        for (ScoredCandidate sc : ranked) {
            if (sc.movie().id() != null && !seen.add(sc.movie().id())) continue;
            pool.add(sc);
            if (sc.score() > maxScore) maxScore = sc.score();
            if (pool.size() >= maxPool) break;
        }
        if (pool.isEmpty()) return List.of();
        if (pool.size() == 1 || limit == 1) return List.of(pool.get(0));

        int n = pool.size();
        double logMax = maxScore > 0 ? Math.log1p(maxScore) : 1.0;
        double[] rel = new double[n];
        for (int i = 0; i < n; i++) {
            rel[i] = Math.max(0.0, Math.log1p(Math.max(0.0, pool.get(i).score())) / logMax);
        }

        boolean[] used = new boolean[n];
        double[] maxSim = new double[n];
        double[] sumSim = new double[n];
        Map<String, Integer> dirCount = new HashMap<>();
        Map<String, Integer> fraCount = new HashMap<>();
        Map<String, Integer> leadCount = new HashMap<>();
        Map<String, Integer> genCount = new HashMap<>();
        Set<String> dirLeadPairs = new HashSet<>();
        Map<Integer, Integer> facetCount = new HashMap<>();
        int[] franchiseCardsChosen = {0};
        int serendipityChosen = 0;

        int target = Math.min(limit, n);
        List<ScoredCandidate> selected = new ArrayList<>(target);

        // 1º item: o de maior relevância
        int bestFirst = 0;
        for (int i = 1; i < n; i++) {
            if (rel[i] > rel[bestFirst]) bestFirst = i;
        }
        if (pick(bestFirst, pool, used, selected, genreIdf, maxSim, sumSim,
                dirCount, fraCount, leadCount, genCount, dirLeadPairs, facetCount, franchiseCardsChosen)) {
            serendipityChosen++;
        }

        while (selected.size() < target) {
            int pos = selected.size(); // 1..target-1
            int bestIdx = -1;
            double bestVal = Double.NEGATIVE_INFINITY;
            boolean allowSerendipityBoost = pos >= 4 && serendipityChosen < config.maxSerendipidadeSlots();

            for (int i = 0; i < n; i++) {
                if (used[i]) continue;
                ScoredCandidate sc = pool.get(i);

                double avgSim = sumSim[i] / pos;
                double redundancy = config.pesoMaxRedundancia() * maxSim[i]
                        + (1.0 - config.pesoMaxRedundancia()) * avgSim;

                double concentration = concentrationFactor(sc.movie(), dirCount, fraCount, leadCount, genCount,
                        dirLeadPairs, franchiseCardsChosen[0]);

                // Ganho marginal de cobertura de faceta do gosto (1 / (1 + count_da_faceta))
                int fUsed = facetCount.getOrDefault(sc.facetIndex(), 0);
                double facetBonus = profile.facets().size() > 1
                        ? config.bonusCoberturaFaceta() / (1.0 + fUsed)
                        : 0.0;

                // Bônus sutil de serendipidade controlada nas posições intermediárias/finais
                double serendipityBonus = (allowSerendipityBoost && sc.serendipityEligible() && rel[i] >= 0.45)
                        ? config.bonusSerendipidade() * rel[i]
                        : 0.0;

                double mmrBase = config.lambda() * rel[i]
                        - (1.0 - config.lambda()) * redundancy * (0.4 + 0.6 * rel[i])
                        + facetBonus
                        + serendipityBonus;
                double val = mmrBase > 0 ? mmrBase * concentration : mmrBase / Math.max(0.1, concentration);

                if (bestIdx == -1 || val > bestVal + 1e-9
                        || (Math.abs(val - bestVal) <= 1e-9 && sc.score() > pool.get(bestIdx).score())) {
                    bestVal = val;
                    bestIdx = i;
                }
            }
            if (bestIdx == -1) break;
            // Qualidade > quantidade: após entregar uma base sólida, não preenche vagas com filler fraco/repetitivo
            if (selected.size() >= 6 && bestVal < 0.08) break;

            if (pick(bestIdx, pool, used, selected, genreIdf, maxSim, sumSim,
                    dirCount, fraCount, leadCount, genCount, dirLeadPairs, facetCount, franchiseCardsChosen)) {
                serendipityChosen++;
            }
        }
        return selected;
    }

    private boolean pick(int idx,
                         List<ScoredCandidate> pool,
                         boolean[] used,
                         List<ScoredCandidate> selected,
                         Map<String, Double> genreIdf,
                         double[] maxSim,
                         double[] sumSim,
                         Map<String, Integer> dirCount,
                         Map<String, Integer> fraCount,
                         Map<String, Integer> leadCount,
                         Map<String, Integer> genCount,
                         Set<String> dirLeadPairs,
                         Map<Integer, Integer> facetCount,
                         int[] franchiseCardsChosen) {
        used[idx] = true;
        ScoredCandidate chosen = pool.get(idx);
        MovieFeatures m = chosen.movie();
        selected.add(chosen);

        facetCount.merge(chosen.facetIndex(), 1, Integer::sum);

        String dKey = m.directorCanonicalKey();
        if (dKey != null) dirCount.merge(dKey, 1, Integer::sum);

        String fKey = m.franchiseKey();
        if (fKey != null) {
            fraCount.merge(fKey, 1, Integer::sum);
            franchiseCardsChosen[0]++;
        }

        for (CastFeature c : m.cast()) {
            if (c.role() == RoleType.PROTAGONIST) {
                String aKey = c.canonicalKey();
                leadCount.merge(aKey, 1, Integer::sum);
                if (dKey != null) dirLeadPairs.add(dKey + "|" + aKey);
            }
        }
        for (IdName g : m.genres()) {
            genCount.merge(g.normalizedName(), 1, Integer::sum);
        }

        for (int i = 0; i < pool.size(); i++) {
            if (used[i]) continue;
            double sim = MovieFeatures.structuralSimilarity(pool.get(i).movie(), m, genreIdf);
            if (sim > maxSim[i]) maxSim[i] = sim;
            sumSim[i] += sim;
        }
        return chosen.serendipityEligible();
    }

    private double concentrationFactor(MovieFeatures m,
                                       Map<String, Integer> dirCount,
                                       Map<String, Integer> fraCount,
                                       Map<String, Integer> leadCount,
                                       Map<String, Integer> genCount,
                                       Set<String> dirLeadPairs,
                                       int totalFranchiseCards) {
        double factor = 1.0;

        String dKey = m.directorCanonicalKey();
        if (dKey != null) {
            int q = dirCount.getOrDefault(dKey, 0);
            if (q >= config.limiteDiretor()) {
                factor *= Math.pow(config.amortecimentoDiretor(), q - config.limiteDiretor() + 1);
            }
        }

        String fKey = m.franchiseKey();
        if (fKey != null) {
            int q = fraCount.getOrDefault(fKey, 0);
            if (q >= config.limiteFranquia()) {
                factor *= Math.pow(config.amortecimentoFranquia(), q - config.limiteFranquia() + 1);
            }
            // Evita que 4 ou 5 continuações de franquias diferentes tomem conta da prateleira inteira
            if (totalFranchiseCards >= 2) {
                factor *= Math.pow(0.68, totalFranchiseCards - 1);
            }
        }

        double minActorFactor = 1.0;
        boolean repeatsPair = false;
        for (CastFeature c : m.cast()) {
            if (c.role() != RoleType.PROTAGONIST) continue;
            String aKey = c.canonicalKey();
            int q = leadCount.getOrDefault(aKey, 0);
            if (q >= config.limiteAtorPrincipal()) {
                double f = Math.pow(config.amortecimentoAtor(), q - config.limiteAtorPrincipal() + 1);
                if (f < minActorFactor) minActorFactor = f;
            }
            if (dKey != null && dirLeadPairs.contains(dKey + "|" + aKey)) {
                repeatsPair = true;
            }
        }
        factor *= minActorFactor;
        if (repeatsPair) factor *= config.amortecimentoDupla();

        if (!m.genres().isEmpty()) {
            double sumG = 0.0;
            for (IdName g : m.genres()) {
                int q = genCount.getOrDefault(g.normalizedName(), 0);
                if (q >= config.limiteGenero()) {
                    sumG += Math.pow(config.amortecimentoGenero(), q - config.limiteGenero() + 1);
                } else {
                    sumG += 1.0;
                }
            }
            factor *= sumG / m.genres().size();
        }

        return factor;
    }
}

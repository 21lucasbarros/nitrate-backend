package com.lucasbarros.nitrate.recommender.hybrid;

import java.util.List;
import java.util.Map;

/**
 * Resultado consolidado do Estágio 1 (geração multi-canal de candidatos).
 * Contém APENAS os ~200 a 500 candidatos únicos recuperados e os sinais de ligação com as âncoras.
 */
public record CandidatePool(
        Map<Long, MovieFeatures> candidates,
        Map<Long, List<AnchorHit>> cfHits,
        Map<Long, List<AnchorHit>> contentHits,
        Map<Long, SocialHit> socialHits,
        Map<Long, Integer> franchiseSteps,        // 1 = próximo capítulo cronológico, 2 = seguinte...
        Map<Long, Double> negCfSimilarity,        // maior/acumulada similaridade CF com rejeitados
        Map<Long, Double> negDismissedSimilarity, // similaridade com dispensados (peso menor)
        Map<Long, Integer> likeCounts,
        int totalActiveUsers,
        Map<String, Double> genreIdf
) {
    /** Ligação de um candidato a uma âncora positiva do usuário (por CF ou por conteúdo). */
    public record AnchorHit(Long anchorMovieId, double similarity, int commonCount) {}

    /** Endosso de usuários com gosto correlacionado / seguidos. */
    public record SocialHit(double score, int neighborCount) {}

    public static CandidatePool empty() {
        return new CandidatePool(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                Map.of(), Map.of(), Map.of(), 0, Map.of());
    }
}

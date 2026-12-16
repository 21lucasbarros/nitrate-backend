package com.lucasbarros.nitrate.recommender.hybrid;

import java.util.Collection;
import java.util.Map;
import java.util.Set;

/**
 * Contrato de recuperação multi-canal (Estágio 1).
 * Implementado por PostgresCandidateSource em produção e por InMemoryCandidateSource na avaliação offline.
 */
public interface CandidateSource {

    /** Carrega atributos leves APENAS dos filmes pedidos (histórico do usuário ou candidatos). */
    Map<Long, MovieFeatures> loadMovieFeatures(Collection<Long> movieIds);

    /** Mapa IDF de gêneros (nome normalizado -> peso em [0.2, 1.0]). */
    Map<String, Double> genreIdf();

    /**
     * Recupera candidatos de todos os canais (CF, Conteúdo, Criadores, Franquias, Social, Cold-start)
     * já excluindo filmes vistos/dispensados/não lançados.
     *
     * @param ignoreUserId na avaliação offline, exclui o próprio usuário do canal colaborativo/social
     */
    CandidatePool retrieve(UserTasteProfile profile,
                           Set<Long> excludedMovieIds,
                           Long ignoreUserId,
                           int maxCandidates);
}

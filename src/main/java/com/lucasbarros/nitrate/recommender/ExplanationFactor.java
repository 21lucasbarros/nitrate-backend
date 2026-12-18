package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.RoleType;
import com.lucasbarros.nitrate.graph.ConnectionType;

import java.util.List;

/**
 * Fator estruturado que efetivamente contribuiu para recomendar um filme.
 * Captura exatamente o tipo de relação, o atributo (diretor, ator, gênero, franquia, tema),
 * a contribuição real ponderada no score (ou peso legado no MovieGraph), as sementes de origem
 * verificáveis daquele fator específico e metadados factuais (suporte e ordem cronológica).
 */
public record ExplanationFactor(
        ConnectionType type,
        String attribute,
        double contribution,
        List<Long> sourceMovieIds,
        List<String> sourceTitles,
        boolean favoriteDeclared,
        RoleType actorRoleInCandidate,
        int supportCount,
        Chronology chronology
) {
    /** Posição cronológica do candidato em relação aos filmes positivos já vistos da mesma franquia. */
    public enum Chronology {
        UNKNOWN,
        BEFORE,
        BETWEEN,
        AFTER
    }

    public ExplanationFactor(ConnectionType type,
                             String attribute,
                             double contribution,
                             List<Long> sourceMovieIds,
                             List<String> sourceTitles,
                             boolean favoriteDeclared,
                             RoleType actorRoleInCandidate) {
        this(type, attribute, contribution, sourceMovieIds, sourceTitles,
                favoriteDeclared, actorRoleInCandidate, 0, Chronology.UNKNOWN);
    }
}

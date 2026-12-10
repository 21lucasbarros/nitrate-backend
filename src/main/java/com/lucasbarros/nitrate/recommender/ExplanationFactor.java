package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.RoleType;
import com.lucasbarros.nitrate.graph.ConnectionType;

import java.util.List;

/**
 * Fator estruturado que efetivamente contribuiu para recomendar um filme.
 * Captura exatamente o tipo de relação, o atributo (diretor, ator, gênero, franquia),
 * a contribuição acumulada após retorno decrescente, as sementes de origem (na ordem
 * mais recente primeiro) e metadados factuais usados para gerar explicações naturais.
 */
public record ExplanationFactor(
        ConnectionType type,
        String attribute,
        double contribution,
        List<Long> sourceMovieIds,
        List<String> sourceTitles,
        boolean favoriteDeclared,
        RoleType actorRoleInCandidate
) {}

package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.GlobalSearchDTO.Group;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Cache dos resultados da busca global, indexado pelo termo normalizado e pelo limite por grupo.
 * Mantém o SearchService desacoplado do armazenamento: hoje roda em memória (instância única),
 * podendo receber uma implementação compartilhada (ex.: Redis) quando a API escalar horizontalmente.
 */
public interface SearchCache {

    Optional<List<Group>> buscar(String chave);

    void guardar(String chave, List<Group> grupos, Duration ttl);

    void limpar();
}

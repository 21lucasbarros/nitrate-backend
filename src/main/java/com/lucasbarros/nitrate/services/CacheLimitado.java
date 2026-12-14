package com.lucasbarros.nitrate.services;

import com.github.benmanes.caffeine.cache.Caffeine;

import java.time.Duration;
import java.util.Map;

/**
 * Caches em memória das respostas do TMDB, com teto e validade. As chaves vêm de ids pedidos por
 * qualquer pessoa, então sem teto o cache cresceria até acabar a memória.
 *
 * Caffeine em vez de um ConcurrentHashMap: o que vence sai da memória sozinho (antes ficava até o
 * cache encher, mesmo que ninguém pedisse de novo), e passando do teto saem os menos usados, não o
 * cache inteiro. Quem lê continua conferindo a validade de cada entrada como antes.
 */
final class CacheLimitado {

    static final int MAX_ENTRADAS = 5_000;

    private CacheLimitado() {
    }

    static <K, V> Map<K, V> novo(Duration validade) {
        return novo(validade, MAX_ENTRADAS);
    }

    static <K, V> Map<K, V> novo(Duration validade, int maxEntradas) {
        return Caffeine.newBuilder()
                .maximumSize(maxEntradas)
                .expireAfterWrite(validade)
                .<K, V>build()
                .asMap();
    }
}

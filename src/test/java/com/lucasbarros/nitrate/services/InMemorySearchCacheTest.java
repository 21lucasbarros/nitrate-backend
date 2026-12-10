package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.GlobalSearchDTO.Group;
import com.lucasbarros.nitrate.dto.GlobalSearchDTO.Type;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InMemorySearchCacheTest {

    private static class RelogioManual extends Clock {
        private Instant agora = Instant.parse("2026-01-01T00:00:00Z");
        void avancar(Duration d) { agora = agora.plus(d); }
        @Override public Instant instant() { return agora; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
    }

    private final RelogioManual relogio = new RelogioManual();
    private final List<Group> grupos = List.of(new Group(Type.MOVIE, 1.0, List.of()));

    @Test
    void guardaEExpiraDepoisDoTtl() {
        InMemorySearchCache cache = new InMemorySearchCache(10, relogio);
        cache.guardar("duna|6", grupos, Duration.ofMinutes(10));

        assertEquals(grupos, cache.buscar("duna|6").orElseThrow());

        relogio.avancar(Duration.ofMinutes(10));
        assertTrue(cache.buscar("duna|6").isEmpty());
        assertEquals(0, cache.tamanho());
    }

    @Test
    void descartaMenosUsadoRecentementeEmVezDeLimparTudo() {
        InMemorySearchCache cache = new InMemorySearchCache(2, relogio);
        cache.guardar("a|6", grupos, Duration.ofMinutes(10));
        cache.guardar("b|6", grupos, Duration.ofMinutes(10));
        // acessa "a" para torná-la mais recente que "b"
        assertTrue(cache.buscar("a|6").isPresent());

        cache.guardar("c|6", grupos, Duration.ofMinutes(10));

        assertEquals(2, cache.tamanho());
        assertTrue(cache.buscar("a|6").isPresent());
        assertTrue(cache.buscar("c|6").isPresent());
        assertTrue(cache.buscar("b|6").isEmpty());
    }

    @Test
    void limpaVencidasAntesDeDescartarEntradasAtivas() {
        InMemorySearchCache cache = new InMemorySearchCache(2, relogio);
        cache.guardar("antiga|6", grupos, Duration.ofMinutes(5));
        cache.guardar("ativa|6", grupos, Duration.ofMinutes(10));

        relogio.avancar(Duration.ofMinutes(6));
        cache.guardar("nova|6", grupos, Duration.ofMinutes(10));

        assertEquals(2, cache.tamanho());
        assertTrue(cache.buscar("ativa|6").isPresent());
        assertTrue(cache.buscar("nova|6").isPresent());
        assertTrue(cache.buscar("antiga|6").isEmpty());
    }
}

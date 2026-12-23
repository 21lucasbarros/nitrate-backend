package com.lucasbarros.nitrate.security;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RateLimitFilterTest {

    @Test
    void separaCotaDeBuscaDaNavegacaoDeCatalogoEDaImportacao() {
        assertEquals(List.of(RateLimitFilter.TMDB_BUSCA), RateLimitFilter.regrasPara("GET", "/search"));
        assertEquals(List.of(RateLimitFilter.TMDB_BUSCA), RateLimitFilter.regrasPara("GET", "/movies/search"));
        assertEquals(List.of(RateLimitFilter.TMDB_BUSCA), RateLimitFilter.regrasPara("GET", "/series/search"));
        assertEquals(List.of(RateLimitFilter.TMDB_BUSCA), RateLimitFilter.regrasPara("GET", "/people/search"));
        assertEquals(List.of(RateLimitFilter.TMDB_BUSCA), RateLimitFilter.regrasPara("GET", "/franchises/search"));

        assertEquals(List.of(RateLimitFilter.TMDB_CATALOGO), RateLimitFilter.regrasPara("GET", "/people/christopher-nolan"));
        assertEquals(List.of(RateLimitFilter.TMDB_CATALOGO), RateLimitFilter.regrasPara("GET", "/franchises"));
        assertEquals(List.of(RateLimitFilter.TMDB_CATALOGO), RateLimitFilter.regrasPara("GET", "/franchises/batman"));

        assertEquals(List.of(RateLimitFilter.TMDB_IMPORTACAO), RateLimitFilter.regrasPara("GET", "/movies/tmdb/157336"));
        assertEquals(List.of(RateLimitFilter.TMDB_IMPORTACAO), RateLimitFilter.regrasPara("GET", "/series/tmdb/1396"));
    }

    @Test
    void detalhesContinuamNaCotaFolgaERotasDeBancoNaoTemCotaTmdb() {
        assertEquals(List.of("tmdb-detalhes"),
                RateLimitFilter.regrasPara("GET", "/movies/10/credits").stream().map(RateLimitFilter.Regra::nome).toList());
        assertEquals(List.of("tmdb-detalhes"),
                RateLimitFilter.regrasPara("GET", "/series/trending").stream().map(RateLimitFilter.Regra::nome).toList());
        assertTrue(RateLimitFilter.regrasPara("GET", "/movies").isEmpty());
        assertTrue(RateLimitFilter.regrasPara("GET", "/users/search").isEmpty());
    }

    @Test
    void consultaPorTmdbIdNaoEntraNaCotaDeImportacao() {
        // a renderização no servidor do Next consulta por aqui com um IP só para todo mundo
        assertTrue(RateLimitFilter.regrasPara("GET", "/movies/lookup/tmdb/157336").isEmpty());
        assertTrue(RateLimitFilter.regrasPara("GET", "/series/lookup/tmdb/1396").isEmpty());
    }

    @Test
    void headSegueAsMesmasRegrasDoGet() {
        assertEquals(List.of(RateLimitFilter.TMDB_BUSCA), RateLimitFilter.regrasPara("HEAD", "/search"));
        assertTrue(RateLimitFilter.regrasPara("POST", "/search").isEmpty());
    }
}

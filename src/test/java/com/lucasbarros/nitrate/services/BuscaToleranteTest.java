package com.lucasbarros.nitrate.services;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuscaToleranteTest {

    record Filme(Long id, String titulo, String original) {
    }

    private static final List<Filme> CATALOGO = List.of(
            new Filme(1L, "Este é o Meu Garoto", "That's My Boy"),
            new Filme(2L, "O Poderoso Chefão", "The Godfather"),
            new Filme(3L, "O Garoto", "The Kid"),
            new Filme(4L, "Meu Malvado Favorito", "Despicable Me"),
            new Filme(5L, "É o Fim", "This Is the End"));

    private final AtomicInteger chamadas = new AtomicInteger();

    // como o TMDB: toda palavra do termo precisa começar alguma palavra de um dos títulos
    private final Function<String, List<Filme>> tmdb = termo -> {
        chamadas.incrementAndGet();
        String[] palavras = BuscaTolerante.normalizar(termo).split(" ");
        List<Filme> achados = new ArrayList<>();
        for (Filme filme : CATALOGO) {
            for (String titulo : List.of(filme.titulo(), filme.original())) {
                List<String> doTitulo = Arrays.asList(BuscaTolerante.normalizar(titulo).split(" "));
                if (Arrays.stream(palavras).allMatch(p -> doTitulo.stream().anyMatch(t -> t.startsWith(p)))) {
                    achados.add(filme);
                    break;
                }
            }
        }
        return achados;
    };

    private List<Long> buscar(String termo) {
        return BuscaTolerante.pesquisar(termo, tmdb, Filme::id, f -> List.of(f.titulo(), f.original()))
                .stream().map(Filme::id).toList();
    }

    @Test
    void esseNoLugarDeEste() {
        assertEquals(1L, buscar("esse é o meu garoto").getFirst());
    }

    @Test
    void tituloEmInglesSemApostrofo() {
        assertEquals(1L, buscar("thats my boy").getFirst());
        assertEquals(1L, buscar("that's my boy").getFirst());
    }

    @Test
    void erroDeDigitacao() {
        assertEquals(2L, buscar("o poderozo chefao").getFirst());
        assertEquals(2L, buscar("the godfater").getFirst());
    }

    @Test
    void buscaQueJaAchaNaoChamaDeNovo() {
        assertEquals(2L, buscar("poderoso chefão").getFirst());
        assertEquals(1, chamadas.get());
        buscar("o pod");
        assertEquals(2, chamadas.get());
    }

    @Test
    void variacaoNaoTrazRuido() {
        List<Long> ids = buscar("esse é o meu garoto");
        assertFalse(ids.contains(5L), "\"É o Fim\" não lembra o termo");
        assertFalse(ids.contains(4L));
    }

    @Test
    void variacoes() {
        List<String> v = BuscaTolerante.variacoes("Esse é o meu garoto");
        assertTrue(v.contains("este e o meu garoto"));
        assertTrue(v.contains("esse e o meu"));
    }
}

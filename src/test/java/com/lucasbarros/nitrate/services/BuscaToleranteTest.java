package com.lucasbarros.nitrate.services;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

    // ---------- em outras línguas ----------

    // um filme que o TMDB acha pelo título em espanhol, mas devolve com o traduzido e o original
    private static final Filme SONHO = new Filme(6L, "Um Sonho de Liberdade", "The Shawshank Redemption");
    private static final List<String> SONHO_EM_OUTRAS_LINGUAS = List.of("Cadena perpetua", "Les Évadés", "Die Verurteilten");

    private final Function<String, List<Filme>> tmdbEmOutrasLinguas = termo -> {
        chamadas.incrementAndGet();
        String alvo = BuscaTolerante.normalizar(termo);
        boolean bate = SONHO_EM_OUTRAS_LINGUAS.stream().anyMatch(t -> BuscaTolerante.normalizar(t).startsWith(alvo));
        return bate ? List.of(new Filme(3L, "O Garoto", "The Kid"), SONHO) : List.of();
    };

    private List<Long> buscarEmOutrasLinguas(String termo, List<Long> pedidos) {
        Map<Long, List<String>> outros = new HashMap<>();
        return BuscaTolerante.pesquisar(termo, tmdbEmOutrasLinguas, Filme::id,
                        f -> {
                            List<String> titulos = new ArrayList<>(List.of(f.titulo(), f.original()));
                            titulos.addAll(outros.getOrDefault(f.id(), List.of()));
                            return titulos;
                        },
                        estranhos -> estranhos.forEach(f -> {
                            pedidos.add(f.id());
                            if (f.id().equals(SONHO.id())) outros.put(f.id(), SONHO_EM_OUTRAS_LINGUAS);
                        }))
                .stream().map(Filme::id).toList();
    }

    @Test
    void tituloEmOutraLinguaNaoPrecisaDasVariacoes() {
        List<Long> pedidos = new ArrayList<>();
        List<Long> ids = buscarEmOutrasLinguas("cadena perpetua", pedidos);

        assertTrue(ids.contains(SONHO.id()));
        assertEquals(1, chamadas.get(), "com o título em espanhol, a busca direta já basta");
        assertEquals(List.of(3L, 6L), pedidos, "pede os outros títulos de quem não se parece com o termo");
    }

    @Test
    void quemJaSeParecePeloTituloNaoPedeOsOutros() {
        List<Long> pedidos = new ArrayList<>();
        BuscaTolerante.pesquisar("o poderoso chefao", tmdb, Filme::id, f -> List.of(f.titulo(), f.original()),
                estranhos -> estranhos.forEach(f -> pedidos.add(f.id())));
        assertTrue(pedidos.isEmpty());
    }

    @Test
    void variacoes() {
        List<String> v = BuscaTolerante.variacoes("Esse é o meu garoto");
        assertTrue(v.contains("este e o meu garoto"));
        assertTrue(v.contains("esse e o meu"));
    }
}

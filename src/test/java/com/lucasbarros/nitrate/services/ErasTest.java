package com.lucasbarros.nitrate.services;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ErasTest {

    private static final Eras.Ator CONNERY = new Eras.Ator(738L, "Sean Connery", null, "James Bond");
    private static final Eras.Ator LAZENBY = new Eras.Ator(10167L, "George Lazenby", null, "James Bond");
    private static final Eras.Ator CRAIG = new Eras.Ator(8784L, "Daniel Craig", null, "James Bond");

    private static Eras.Ator coadjuvante(String personagem) {
        return new Eras.Ator(1L + personagem.length(), "Fulano", null, personagem);
    }

    @Test
    void personagemRecorrenteComAtoresDiferentesViraEras() {
        Map<Long, List<Eras.Ator>> elencos = new HashMap<>();
        elencos.put(1L, List.of(CONNERY, coadjuvante("Honey Ryder")));
        elencos.put(2L, List.of(CONNERY));
        elencos.put(3L, List.of(LAZENBY));
        elencos.put(4L, List.of(CRAIG));
        // Craig não é o primeiro dos créditos neste, mas é quem faz o Bond
        elencos.put(5L, List.of(coadjuvante("Vesper Lynd"), new Eras.Ator(8784L, "Daniel Craig", null, "Commander James Bond")));
        // anunciado, sem elenco
        List<Long> ordem = List.of(1L, 2L, 3L, 4L, 5L, 6L);

        List<Eras.Era> eras = Eras.dividir(ordem, elencos);

        assertEquals(4, eras.size());
        assertEquals("Sean Connery", eras.get(0).ator().nome());
        assertEquals(List.of(1L, 2L), eras.get(0).filmes());
        assertEquals("George Lazenby", eras.get(1).ator().nome());
        assertEquals(List.of(4L, 5L), eras.get(2).filmes());
        assertNull(eras.get(3).ator());
        assertEquals(List.of(6L), eras.get(3).filmes());
    }

    @Test
    void mesmoAtorEmTodosNaoTemEras() {
        Eras.Ator woody = new Eras.Ator(31L, "Tom Hanks", null, "Woody (voice)");
        Map<Long, List<Eras.Ator>> elencos = Map.of(1L, List.of(woody), 2L, List.of(woody), 3L, List.of(woody));
        assertTrue(Eras.dividir(List.of(1L, 2L, 3L), elencos).isEmpty());
    }

    @Test
    void protagonistasDiferentesNaoTemEras() {
        // cada filme com um personagem: não há um papel que passa de ator para ator
        Map<Long, List<Eras.Ator>> elencos = Map.of(
                1L, List.of(new Eras.Ator(1L, "A", null, "Taylor")),
                2L, List.of(new Eras.Ator(2L, "B", null, "Brent")),
                3L, List.of(new Eras.Ator(3L, "C", null, "Caesar")));
        assertTrue(Eras.dividir(List.of(1L, 2L, 3L), elencos).isEmpty());
    }

    @Test
    void chaveDoPersonagem() {
        assertEquals("james bond", Eras.chave("James Bond / 007"));
        assertEquals("woody", Eras.chave("Woody (voice)"));
        assertEquals("", Eras.chave(null));
    }
}

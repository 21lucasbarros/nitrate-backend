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
    void nomesDoPersonagem() {
        assertEquals(Set.of("james bond", "007"), Eras.nomes("James Bond / 007"));
        assertEquals(Set.of("batman", "bruce wayne"), Eras.nomes("Batman (Bruce Wayne)"));
        assertEquals(Set.of("bruce wayne", "batman"), Eras.nomes("Bruce Wayne / The Batman"));
        assertEquals(Set.of("woody"), Eras.nomes("Woody (voice)"));
        assertEquals(Set.of("bruce wayne"), Eras.nomes("Bruce Wayne (uncredited)"));
        // "X-23" e "X-24" não viram um "x" que casa com o Professor X
        assertEquals(Set.of("laura", "x 23"), Eras.nomes("Laura / X-23"));
        assertTrue(Eras.nomes(null).isEmpty());
        assertTrue(Eras.mesmoNome("james bond", "commander james bond"));
        assertFalse(Eras.mesmoNome("bruce wayne", "bruce banner"));
        assertTrue(Eras.voz("Miles Morales (voice)"));
    }

    private static Eras.Ator ator(long id, String nome, String personagem) {
        return new Eras.Ator(id, nome, null, personagem);
    }

    @Test
    void batmanComOsNomesEmQualquerOrdem() {
        // como o TMDB escreve: "Batman / Bruce Wayne" (Keaton), "Bruce Wayne" (Bale), "Bruce Wayne / The Batman" (Pattinson)
        Map<Long, List<Eras.Ator>> elencos = new HashMap<>();
        elencos.put(1L, List.of(ator(1, "Adam West", "Batman (Bruce Wayne)")));
        elencos.put(2L, List.of(ator(2, "Michael Keaton", "Batman / Bruce Wayne"), ator(9, "Jack Nicholson", "Joker / Jack Napier")));
        elencos.put(3L, List.of(ator(2, "Michael Keaton", "Batman / Bruce Wayne")));
        elencos.put(4L, List.of(ator(3, "Christian Bale", "Bruce Wayne / Batman")));
        elencos.put(5L, List.of(ator(3, "Christian Bale", "Bruce Wayne"), ator(10, "Heath Ledger", "Joker")));
        elencos.put(6L, List.of(ator(4, "Robert Pattinson", "Bruce Wayne / The Batman")));
        // anunciado, com elenco: ainda não é era, fica nos próximos
        elencos.put(7L, List.of(ator(4, "Robert Pattinson", "Bruce Wayne / The Batman")));
        List<Long> ordem = List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L);

        List<Eras.Era> eras = Eras.dividir(ordem, elencos, Set.of(1L, 2L, 3L, 4L, 5L, 6L), List.of());

        assertEquals(List.of("Adam West", "Michael Keaton", "Christian Bale", "Robert Pattinson"),
                eras.stream().filter(e -> e.ator() != null).map(e -> e.ator().nome()).toList());
        assertEquals(List.of(4L, 5L), eras.get(2).filmes());
        assertEquals(List.of(6L), eras.get(3).filmes());
        assertNull(eras.getLast().ator());
        assertEquals(List.of(7L), eras.getLast().filmes());
    }

    @Test
    void personagemQueNaoProtagonizaAMaiorParteNaoDivide() {
        // Planeta dos Macacos: o César é o primeiro dos créditos em metade dos filmes
        Map<Long, List<Eras.Ator>> elencos = new HashMap<>();
        elencos.put(1L, List.of(ator(1, "Charlton Heston", "George Taylor")));
        elencos.put(2L, List.of(ator(2, "James Franciscus", "Brent")));
        elencos.put(3L, List.of(ator(3, "Roddy McDowall", "Caesar")));
        elencos.put(4L, List.of(ator(3, "Roddy McDowall", "Caesar")));
        elencos.put(5L, List.of(ator(4, "Andy Serkis", "Caesar")));
        elencos.put(6L, List.of(ator(5, "Owen Teague", "Noa"), ator(6, "Kevin Durand", "Proximus Caesar")));
        assertTrue(Eras.dividir(List.of(1L, 2L, 3L, 4L, 5L, 6L), elencos).isEmpty());
    }

    @Test
    void papelDeVozNaoViraEra() {
        // as crianças que dublam Charlie Brown mudam a cada filme, mas não são interpretações
        Map<Long, List<Eras.Ator>> elencos = Map.of(
                1L, List.of(ator(1, "Peter Robbins", "Charlie Brown (voice)")),
                2L, List.of(ator(2, "Chad Webber", "Charlie Brown (voice)")),
                3L, List.of(ator(3, "Duncan Watson", "Charlie Brown (voice)")));
        assertTrue(Eras.dividir(List.of(1L, 2L, 3L), elencos).isEmpty());
    }

    @Test
    void personagemDeclaradoMesmoSemSerOPrimeiro() {
        // o Hulk: o primeiro dos créditos só nos filmes solo, mas o catálogo diz que a franquia é dele;
        // Norton e Ruffalo são duas eras da mesma continuidade
        Map<Long, List<Eras.Ator>> elencos = new HashMap<>();
        elencos.put(1L, List.of(ator(1, "Eric Bana", "Bruce Banner")));
        elencos.put(2L, List.of(ator(2, "Edward Norton", "Bruce Banner")));
        elencos.put(3L, List.of(ator(9, "Robert Downey Jr.", "Tony Stark / Iron Man"), ator(3, "Mark Ruffalo", "Bruce Banner / The Hulk")));
        elencos.put(4L, List.of(ator(10, "Chris Hemsworth", "Thor"), ator(3, "Mark Ruffalo", "Bruce Banner / Hulk")));
        List<Long> ordem = List.of(1L, 2L, 3L, 4L);

        assertTrue(Eras.dividir(ordem, elencos).isEmpty());
        List<Eras.Era> eras = Eras.dividir(ordem, elencos, Set.copyOf(ordem), List.of("Bruce Banner", "Hulk"));
        assertEquals(List.of("Eric Bana", "Edward Norton", "Mark Ruffalo"), eras.stream().map(e -> e.ator().nome()).toList());
        assertEquals(List.of(3L, 4L), eras.get(2).filmes());
    }
}

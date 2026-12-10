package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.*;
import com.lucasbarros.nitrate.graph.MovieGraph;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MmrDiversifierTest {

    private long proximoId = 1;

    private Movie filme(String titulo, Director diretor, Franchise franquia, Genre... generos) {
        Movie m = new Movie(titulo, 2000, 7.5, diretor, franquia);
        m.setId(proximoId++);
        for (Genre g : generos) m.getGenres().add(g);
        return m;
    }

    private static void adicionarAtor(Movie m, Actor ator, RoleType papel) {
        m.getCast().add(new MovieCast(m, ator, papel));
    }

    @Test
    void primeiroItemESempreOMaisRelevante() {
        Director scorsese = new Director("Martin Scorsese");
        Director fincher = new Director("David Fincher");
        Movie a = filme("Taxi Driver", scorsese, null);
        Movie b = filme("Zodíaco", fincher, null);

        MovieGraph grafo = new MovieGraph(List.of(a, b));
        List<RecommendationResult> candidatos = List.of(
                new RecommendationResult(a, 10.0, List.of("m1")),
                new RecommendationResult(b, 8.0, List.of("m2")));

        List<RecommendationResult> res = new MmrDiversifier().selecionar(candidatos, Set.of(), grafo, 2, null);
        assertEquals(List.of(a, b), res.stream().map(RecommendationResult::getMovie).toList());
    }

    @Test
    void evitaRepetirMesmoAtorPrincipalEDuplaDiretorAtor() {
        Director scorsese = new Director("Martin Scorsese");
        Director mann = new Director("Michael Mann");
        Director fincher = new Director("David Fincher");
        Director lumet = new Director("Sidney Lumet");

        Actor deNiro = new Actor("Robert De Niro");
        Actor pacino = new Actor("Al Pacino");
        Actor gyllenhaal = new Actor("Jake Gyllenhaal");
        Actor newman = new Actor("Paul Newman");

        Genre crime = new Genre("Crime");
        Genre drama = new Genre("Drama");
        Genre misterio = new Genre("Mistério");

        Movie taxiDriver = filme("Taxi Driver", scorsese, null, crime, drama);
        adicionarAtor(taxiDriver, deNiro, RoleType.PROTAGONIST);

        Movie irlandes = filme("O Irlandês", scorsese, null, crime, drama);
        adicionarAtor(irlandes, deNiro, RoleType.PROTAGONIST);

        Movie cassino = filme("Cassino", scorsese, null, crime, drama);
        adicionarAtor(cassino, deNiro, RoleType.PROTAGONIST);

        Movie ronin = filme("Ronin", new Director("John Frankenheimer"), null, crime);
        adicionarAtor(ronin, deNiro, RoleType.PROTAGONIST);

        Movie bronx = filme("Desafio no Bronx", new Director("Robert De Niro"), null, crime, drama);
        adicionarAtor(bronx, deNiro, RoleType.PROTAGONIST);

        Movie zodiaco = filme("Zodíaco", fincher, null, crime, misterio);
        adicionarAtor(zodiaco, gyllenhaal, RoleType.PROTAGONIST);

        Movie colateral = filme("Colateral", mann, null, crime, drama);
        adicionarAtor(colateral, pacino, RoleType.PROTAGONIST);

        Movie veredito = filme("O Veredito", lumet, null, drama);
        adicionarAtor(veredito, newman, RoleType.PROTAGONIST);

        List<Movie> todos = List.of(taxiDriver, irlandes, cassino, ronin, bronx, zodiaco, colateral, veredito);
        MovieGraph grafo = new MovieGraph(todos);

        // Pontuações originais simulando o viés de De Niro + Scorsese
        List<RecommendationResult> candidatos = List.of(
                new RecommendationResult(taxiDriver, 10.0, List.of("Scorsese + De Niro")),
                new RecommendationResult(irlandes, 9.6, List.of("Scorsese + De Niro")),
                new RecommendationResult(cassino, 9.2, List.of("Scorsese + De Niro")),
                new RecommendationResult(ronin, 8.7, List.of("De Niro")),
                new RecommendationResult(bronx, 8.4, List.of("De Niro")),
                new RecommendationResult(zodiaco, 8.2, List.of("Fincher")),
                new RecommendationResult(colateral, 8.0, List.of("Mann")),
                new RecommendationResult(veredito, 7.6, List.of("Lumet"))
        );

        List<RecommendationResult> selecionados = new MmrDiversifier().selecionar(candidatos, Set.of(), grafo, 5, null);
        List<Movie> filmes = selecionados.stream().map(RecommendationResult::getMovie).toList();

        assertEquals(taxiDriver, filmes.get(0));
        assertTrue(filmes.contains(zodiaco), "Zodíaco deveria subir por diversificação: " + filmes);
        assertTrue(filmes.contains(colateral), "Colateral deveria subir por diversificação: " + filmes);
        assertTrue(filmes.contains(veredito), "O Veredito deveria subir por diversificação: " + filmes);

        long qtdDeNiro = filmes.stream()
                .filter(f -> f.getCast().stream().anyMatch(c -> c.getActor().getName().equals("Robert De Niro")))
                .count();
        assertTrue(qtdDeNiro <= 2, "Não deveria concentrar mais de 2 filmes do De Niro no top 5, veio " + qtdDeNiro + ": " + filmes);
    }

    @Test
    void penalidadeGradualNaoDescartaFilmeQuandoNaoHaAlternativaMelhor() {
        Director nolan = new Director("Christopher Nolan");
        List<Movie> todos = new ArrayList<>();
        List<RecommendationResult> candidatos = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            Movie m = filme("Filme Nolan " + i, nolan, null);
            todos.add(m);
            candidatos.add(new RecommendationResult(m, 10.0 - i, List.of("mesmo diretor")));
        }

        MovieGraph grafo = new MovieGraph(todos);
        // Como só existem 4 filmes no pool, penalidade gradual ainda completa a lista sem jogar fora
        List<RecommendationResult> selecionados = new MmrDiversifier().selecionar(candidatos, Set.of(), grafo, 4, null);
        assertEquals(4, selecionados.size());
    }

    @Test
    void excluiFilmesJaRegistradosEDuplicados() {
        Movie a = filme("A", new Director("D1"), null);
        Movie b = filme("B", new Director("D2"), null);
        MovieGraph grafo = new MovieGraph(List.of(a, b));
        List<RecommendationResult> candidatos = List.of(
                new RecommendationResult(a, 10.0, List.of("m")),
                new RecommendationResult(b, 8.0, List.of("m")),
                new RecommendationResult(b, 7.0, List.of("m")));

        List<RecommendationResult> res = new MmrDiversifier().selecionar(candidatos, Set.of(a.getId()), grafo, 5, null);
        assertEquals(List.of(b), res.stream().map(RecommendationResult::getMovie).toList());
    }
}

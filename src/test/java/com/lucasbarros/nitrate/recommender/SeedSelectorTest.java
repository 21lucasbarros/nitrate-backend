package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.*;
import com.lucasbarros.nitrate.graph.MovieGraph;
import com.lucasbarros.nitrate.services.RecommendationService.Registro;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SeedSelectorTest {

    private long proximoId = 1;

    private Movie filme(String titulo, int ano, Director diretor, Genre... generos) {
        Movie m = new Movie(titulo, ano, 8.0, diretor, null);
        m.setId(proximoId++);
        for (Genre g : generos) m.getGenres().add(g);
        return m;
    }

    private static Registro reg(Movie m, double nota, boolean liked, int diasAtras) {
        return new Registro(m.getId(), nota, liked, LocalDate.now().minusDays(diasAtras), Instant.now());
    }

    @Test
    void combinaTresRecentesComDuasHistoricasDiversas() {
        Director scorsese = new Director("Martin Scorsese");
        Director mann = new Director("Michael Mann");
        Director fincher = new Director("David Fincher");
        Director lumet = new Director("Sidney Lumet");
        Director villeneuve = new Director("Denis Villeneuve");
        Director miyazaki = new Director("Hayao Miyazaki");

        Actor deNiro = new Actor("Robert De Niro");

        Genre crime = new Genre("Crime");
        Genre drama = new Genre("Drama");
        Genre scifi = new Genre("Ficção científica");
        Genre animacao = new Genre("Animação");

        Movie dozeHomens = filme("12 Homens e uma Sentença", 1957, lumet, drama);
        Movie bonsCompanheiros = filme("Os Bons Companheiros", 1990, scorsese, crime, drama);
        bonsCompanheiros.getCast().add(new MovieCast(bonsCompanheiros, deNiro, RoleType.PROTAGONIST));
        Movie millennium = filme("Millennium", 2011, fincher, crime, drama);

        // 4º e 5º mais recentes são repetitivos (Scorsese e De Niro + Crime/Drama)
        Movie infiltrados = filme("Os Infiltrados", 2006, scorsese, crime, drama);
        Movie fogoContraFogo = filme("Fogo Contra Fogo", 1995, mann, crime, drama);
        fogoContraFogo.getCast().add(new MovieCast(fogoContraFogo, deNiro, RoleType.PROTAGONIST));

        // Históricos bem avaliados e de universos diferentes
        Movie chegada = filme("A Chegada", 2016, villeneuve, scifi);
        Movie chihiro = filme("A Viagem de Chihiro", 2001, miyazaki, animacao);

        MovieGraph grafo = new MovieGraph(List.of(
                dozeHomens, bonsCompanheiros, millennium, infiltrados, fogoContraFogo, chegada, chihiro));

        List<Registro> registros = List.of(
                reg(dozeHomens, 5.0, true, 1),
                reg(bonsCompanheiros, 4.5, false, 2),
                reg(millennium, 4.5, true, 3),
                reg(infiltrados, 4.5, true, 4),
                reg(fogoContraFogo, 5.0, true, 5),
                reg(chegada, 5.0, true, 60),
                reg(chihiro, 5.0, true, 90)
        );

        SeedSelector.Resultado res = new SeedSelector().selecionar(registros, grafo, LocalDate.now());

        assertEquals(5, res.sementes().size());
        // As 3 mais recentes são preservadas
        assertTrue(res.sementes().containsKey(dozeHomens.getId()));
        assertTrue(res.sementes().containsKey(bonsCompanheiros.getId()));
        assertTrue(res.sementes().containsKey(millennium.getId()));
        // As 2 vagas históricas trazem diversidade em vez de repetir Scorsese/Crime
        assertTrue(res.sementes().containsKey(chegada.getId()), "Deveria escolher A Chegada como semente histórica");
        assertTrue(res.sementes().containsKey(chihiro.getId()), "Deveria escolher Chihiro como semente histórica");
        // Semente recente continua pesando mais que semente antiga de mesma nota
        assertTrue(res.sementes().get(dozeHomens.getId()) > res.sementes().get(chihiro.getId()));
    }

    @Test
    void comMenosDeCincoPositivosUsaTodosDisponiveis() {
        Movie a = filme("A", 2020, new Director("D1"), new Genre("Drama"));
        Movie b = filme("B", 2021, new Director("D2"), new Genre("Ação"));
        MovieGraph grafo = new MovieGraph(List.of(a, b));

        SeedSelector.Resultado res = new SeedSelector().selecionar(
                List.of(reg(a, 4.5, true, 1), reg(b, 4.0, false, 10)), grafo, LocalDate.now());

        assertEquals(2, res.sementes().size());
        assertEquals(2, res.curtidasReais());
    }

    @Test
    void filmeReassistidoComNotaBaixaNaoEntraComoSementePositiva() {
        Movie a = filme("A", 2020, new Director("D1"), new Genre("Drama"));
        Movie b = filme("B", 2021, new Director("D2"), new Genre("Ação"));
        MovieGraph grafo = new MovieGraph(List.of(a, b));

        // Reassistiu A ontem e deu 1.5, embora há um ano tivesse dado 4.5
        List<Registro> registros = List.of(
                reg(a, 1.5, false, 1),
                reg(b, 4.5, true, 5),
                reg(a, 4.5, true, 365)
        );

        SeedSelector.Resultado res = new SeedSelector().selecionar(registros, grafo, LocalDate.now());
        assertFalse(res.sementes().containsKey(a.getId()));
        assertTrue(res.sementes().containsKey(b.getId()));
    }
}

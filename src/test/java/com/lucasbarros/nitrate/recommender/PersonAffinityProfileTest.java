package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.*;
import com.lucasbarros.nitrate.graph.ConnectionType;
import com.lucasbarros.nitrate.graph.MovieGraph;
import com.lucasbarros.nitrate.services.RecommendationService.Registro;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PersonAffinityProfileTest {

    private long proximoId = 1;

    private Movie filme(String titulo, Director diretor, Genre... generos) {
        Movie m = new Movie(titulo, 2000, 7.8, diretor, null);
        m.setId(proximoId++);
        for (Genre g : generos) m.getGenres().add(g);
        return m;
    }

    private static Registro reg(Movie m, double nota, boolean liked, int diasAtras) {
        return new Registro(m.getId(), nota, liked, LocalDate.now().minusDays(diasAtras), Instant.now());
    }

    @Test
    void favoritoDeclaradoRecebeBonusModeradoENaoDominaOGrafo() {
        Movie candidato = filme("Taxi Driver", new Director("Martin Scorsese"), new Genre("Crime"));
        Actor deNiro = new Actor("Robert De Niro");
        candidato.getCast().add(new MovieCast(candidato, deNiro, RoleType.PROTAGONIST));

        double multAtor = PersonAffinityProfile.VAZIO.multiplicador(
                ConnectionType.ACTOR, "Robert De Niro", candidato, true);
        double multDiretor = PersonAffinityProfile.VAZIO.multiplicador(
                ConnectionType.DIRECTOR, "Martin Scorsese", candidato, true);

        assertTrue(multAtor > 1.0 && multAtor <= 1.25, "Multiplicador de ator deveria ser moderado: " + multAtor);
        assertTrue(multDiretor > 1.0 && multDiretor <= 1.35, "Multiplicador de diretor deveria ser moderado: " + multDiretor);
        assertTrue(multDiretor > multAtor, "Diretor favorito deve pesar um pouco mais que ator favorito");
    }

    @Test
    void descobreAfinidadeAutomaticamenteComPeloMenosDoisFilmesPositivos() {
        Director villeneuve = new Director("Denis Villeneuve");
        Director outro = new Director("Outro Diretor");
        Genre scifi = new Genre("Ficção científica");

        Movie chegada = filme("A Chegada", villeneuve, scifi);
        Movie bladeRunner = filme("Blade Runner 2049", villeneuve, scifi);
        Movie duna = filme("Duna", villeneuve, scifi);
        Movie solto = filme("Filme Solto", outro, scifi);

        MovieGraph grafo = new MovieGraph(List.of(chegada, bladeRunner, duna, solto));
        List<Registro> registros = List.of(
                reg(chegada, 5.0, true, 10),
                reg(bladeRunner, 4.5, true, 30),
                reg(solto, 5.0, true, 5)
        );

        PersonAffinityProfile perfil = PersonAffinityProfile.construir(registros, grafo, LocalDate.now());

        assertTrue(perfil.bonusDescobertoDiretor("Denis Villeneuve") > 0.05,
                "Deveria descobrir afinidade por Villeneuve com 2 filmes muito bem avaliados");
        assertEquals(0.0, perfil.bonusDescobertoDiretor("Outro Diretor"), 1e-9,
                "Um único filme positivo não deve bastar para afinidade descoberta");

        double multDescoberto = perfil.multiplicador(ConnectionType.DIRECTOR, "Denis Villeneuve", duna, false);
        assertTrue(multDescoberto > 1.05 && multDescoberto <= 1.18, "Bônus descoberto: " + multDescoberto);
    }

    @Test
    void influenciaContextualizadaAtenuaFilmeForaDoContextoDeGeneros() {
        Actor deNiro = new Actor("Robert De Niro");
        Genre crime = new Genre("Crime");
        Genre drama = new Genre("Drama");
        Genre comedia = new Genre("Comédia");

        Movie bonsCompanheiros = filme("Os Bons Companheiros", new Director("Martin Scorsese"), crime, drama);
        bonsCompanheiros.getCast().add(new MovieCast(bonsCompanheiros, deNiro, RoleType.PROTAGONIST));
        Movie fogoContraFogo = filme("Fogo Contra Fogo", new Director("Michael Mann"), crime, drama);
        fogoContraFogo.getCast().add(new MovieCast(fogoContraFogo, deNiro, RoleType.PROTAGONIST));

        Movie taxiDriver = filme("Taxi Driver", new Director("Martin Scorsese"), crime, drama);
        taxiDriver.getCast().add(new MovieCast(taxiDriver, deNiro, RoleType.PROTAGONIST));
        Movie comediaAleatoria = filme("Vovô Sem Vergonha", new Director("Dan Mazer"), comedia);
        comediaAleatoria.getCast().add(new MovieCast(comediaAleatoria, deNiro, RoleType.PROTAGONIST));

        MovieGraph grafo = new MovieGraph(List.of(bonsCompanheiros, fogoContraFogo, taxiDriver, comediaAleatoria));
        PersonAffinityProfile perfil = PersonAffinityProfile.construir(
                List.of(reg(bonsCompanheiros, 4.5, true, 2), reg(fogoContraFogo, 5.0, true, 5)),
                grafo, LocalDate.now());

        double multNoContexto = perfil.multiplicador(ConnectionType.ACTOR, "Robert De Niro", taxiDriver, true);
        double multForaContexto = perfil.multiplicador(ConnectionType.ACTOR, "Robert De Niro", comediaAleatoria, true);

        assertTrue(multNoContexto > multForaContexto + 0.08,
                "Filme no contexto Crime/Drama (" + multNoContexto + ") deveria superar comédia isolada (" + multForaContexto + ")");
        assertTrue(multForaContexto > 1.0, "Favorito declarado fora do contexto ainda recebe pequeno reconhecimento");
    }

    @Test
    void cameoDeAtorFavoritoRecebeBoostMenorQueProtagonista() {
        Actor deNiro = new Actor("Robert De Niro");
        Genre crime = new Genre("Crime");

        Movie protag = filme("Protagonista", new Director("D1"), crime);
        protag.getCast().add(new MovieCast(protag, deNiro, RoleType.PROTAGONIST));
        Movie cameo = filme("Cameo", new Director("D2"), crime);
        cameo.getCast().add(new MovieCast(cameo, deNiro, RoleType.CAMEO));

        double multProtag = PersonAffinityProfile.VAZIO.multiplicador(ConnectionType.ACTOR, "Robert De Niro", protag, true);
        double multCameo = PersonAffinityProfile.VAZIO.multiplicador(ConnectionType.ACTOR, "Robert De Niro", cameo, true);

        assertTrue(multProtag > multCameo, "Protagonista (" + multProtag + ") > Cameo (" + multCameo + ")");
    }

    @Test
    void retornoDecrescentePorMesmoAtributoValorizaDoisAtoresDistintosMaisQueUmRepetido() {
        Actor deNiro = new Actor("Robert De Niro");
        Actor pacino = new Actor("Al Pacino");

        Movie seed1 = filme("Seed 1", new Director("D1"));
        seed1.getCast().add(new MovieCast(seed1, deNiro, RoleType.PROTAGONIST));

        Movie seed2 = filme("Seed 2", new Director("D2"));
        seed2.getCast().add(new MovieCast(seed2, deNiro, RoleType.PROTAGONIST));
        seed2.getCast().add(new MovieCast(seed2, pacino, RoleType.PROTAGONIST));

        // Candidato A conecta 2x apenas pelo De Niro
        Movie candSoDeNiro = filme("Só De Niro", new Director("D3"));
        candSoDeNiro.getCast().add(new MovieCast(candSoDeNiro, deNiro, RoleType.PROTAGONIST));

        // Candidato B conecta 1x por De Niro (via seed1) + 1x por Pacino (via seed2)
        // Mas para isolar a comparação: Seed3 só com Pacino
        Movie seed3 = filme("Seed 3", new Director("D5"));
        seed3.getCast().add(new MovieCast(seed3, pacino, RoleType.PROTAGONIST));

        Movie candDoisAtores = filme("De Niro e Pacino", new Director("D4"));
        candDoisAtores.getCast().add(new MovieCast(candDoisAtores, deNiro, RoleType.PROTAGONIST));
        candDoisAtores.getCast().add(new MovieCast(candDoisAtores, pacino, RoleType.PROTAGONIST));

        // Usando seed1 (De Niro) e seed3 (Pacino) vs seed1 (De Niro) e seed2sóDeNiro
        Movie seed2SoDeNiro = filme("Seed 2 só De Niro", new Director("D6"));
        seed2SoDeNiro.getCast().add(new MovieCast(seed2SoDeNiro, deNiro, RoleType.PROTAGONIST));

        MovieGraph grafo = new MovieGraph(List.of(seed1, seed2SoDeNiro, seed3, candSoDeNiro, candDoisAtores));

        // Com controleFavoritos ligado: repetir o mesmo ator duas vezes decai mais rápido que dois atores diferentes
        UserPreferences p1 = new UserPreferences();
        p1.addLikedMovie(seed1);
        p1.addLikedMovie(seed2SoDeNiro);
        double scoreMesmoAtor = new RecommendationEngine(grafo, RecommendationEngine.Opcoes.PADRAO)
                .recommend(p1, 5).stream()
                .filter(r -> r.getMovie().equals(candSoDeNiro)).findFirst().orElseThrow().getScore();

        UserPreferences p2 = new UserPreferences();
        p2.addLikedMovie(seed1);
        p2.addLikedMovie(seed3);
        double scoreDoisAtores = new RecommendationEngine(grafo, RecommendationEngine.Opcoes.PADRAO)
                .recommend(p2, 5).stream()
                .filter(r -> r.getMovie().equals(candDoisAtores)).findFirst().orElseThrow().getScore();

        assertTrue(scoreDoisAtores > scoreMesmoAtor,
                "Dois atores independentes (" + scoreDoisAtores + ") deveriam somar mais que o mesmo ator repetido (" + scoreMesmoAtor + ")");
    }
}

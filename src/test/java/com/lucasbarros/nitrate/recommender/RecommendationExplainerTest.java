package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.*;
import com.lucasbarros.nitrate.graph.MovieGraph;
import com.lucasbarros.nitrate.services.RecommendationService;
import com.lucasbarros.nitrate.services.RecommendationService.Ajustes;
import com.lucasbarros.nitrate.services.RecommendationService.Entrada;
import com.lucasbarros.nitrate.services.RecommendationService.Favorito;
import com.lucasbarros.nitrate.services.RecommendationService.Registro;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class RecommendationExplainerTest {

    private final RecommendationService service = new RecommendationService();
    private long proximoId = 1;

    private Movie filme(String titulo, int ano, double rating, Director diretor, Franchise franquia, Genre... generos) {
        Movie m = new Movie(titulo, ano, rating, diretor, franquia);
        m.setId(proximoId++);
        for (Genre g : generos) m.getGenres().add(g);
        return m;
    }

    private static void cast(Movie m, Actor ator, RoleType papel) {
        m.getCast().add(new MovieCast(m, ator, papel));
    }

    private static Registro reg(Movie m, Double nota, boolean liked, int diasAtras) {
        return new Registro(m.getId(), nota, liked, LocalDate.now().minusDays(diasAtras), Instant.now());
    }

    @Test
    void naoConfundeTerAssistidoSemNotaComTerGostado() {
        Director nolan = new Director("Christopher Nolan");
        Movie assistido = filme("Oppenheimer", 2023, 8.2, nolan, null);
        Movie candidato = filme("Interstellar", 2014, 8.4, nolan, null);

        MovieGraph grafo = new MovieGraph(List.of(assistido, candidato));
        // Registrado SEM nota e SEM curtida (semente reserva)
        Entrada entrada = new Entrada(1L, List.of(reg(assistido, null, false, 2)),
                List.of(), null, List.of(), List.of());

        List<RecommendationResult> res = service.calcular(entrada, Ajustes.PADRAO, grafo);
        assertEquals(1, res.size());
        String exp = res.get(0).getExplanation();
        assertNotNull(exp);
        String lower = exp.toLowerCase(Locale.ROOT);
        assertTrue(exp.contains("Christopher Nolan") && exp.contains("Oppenheimer"), exp);
        assertFalse(lower.contains("gostou") || lower.contains("curtiu") || lower.contains("adorou")
                        || lower.contains("avaliou bem") || lower.contains("avaliou positivamente") || lower.contains("avaliou muito bem"),
                "Não deveria afirmar que o usuário gostou quando só assistiu sem nota: " + exp);
    }

    @Test
    void naoAfirmaAfinidadeRecorrenteComDiretorAposUmUnicoFilme() {
        Director scorsese = new Director("Martin Scorsese");
        Movie visto = filme("Os Bons Companheiros", 1990, 8.5, scorsese, null);
        Movie candidato = filme("Cassino", 1995, 8.0, scorsese, null);

        MovieGraph grafo = new MovieGraph(List.of(visto, candidato));
        Entrada entrada = new Entrada(1L, List.of(reg(visto, 4.0, false, 2)),
                List.of(), null, List.of(), List.of());

        String exp = service.calcular(entrada, Ajustes.PADRAO, grafo).get(0).getExplanation();
        assertNotNull(exp);
        String lower = exp.toLowerCase(Locale.ROOT);
        assertTrue(exp.contains("Martin Scorsese") && exp.contains("Os Bons Companheiros"), exp);
        assertFalse(lower.contains("favoritos") || lower.contains("padrão") || lower.contains("recorrente"),
                "Com apenas um filme sem favorito declarado, não deveria afirmar padrão recorrente: " + exp);
    }

    @Test
    void combinaDiretorEAtorNaturalmenteQuandoAmbosContribuem() {
        Director scorsese = new Director("Martin Scorsese");
        Actor deNiro = new Actor("Robert De Niro");
        Movie bons = filme("Os Bons Companheiros", 1990, 8.5, scorsese, null);
        cast(bons, deNiro, RoleType.PROTAGONIST);
        Movie cassino = filme("Cassino", 1995, 8.0, scorsese, null);
        cast(cassino, deNiro, RoleType.PROTAGONIST);

        MovieGraph grafo = new MovieGraph(List.of(bons, cassino));
        Entrada entrada = new Entrada(1L, List.of(reg(bons, 5.0, true, 1)),
                List.of(), null, List.of(), List.of());

        String exp = service.calcular(entrada, Ajustes.PADRAO, grafo).get(0).getExplanation();
        assertNotNull(exp);
        assertTrue(exp.contains("Martin Scorsese"), exp);
        assertTrue(exp.contains("Robert De Niro"), exp);
        assertTrue(exp.contains("Os Bons Companheiros"), exp);
        assertFalse(exp.contains("Cassino"), "Não deveria repetir o título do filme recomendado: " + exp);
    }

    @Test
    void franquiaComMesmoNomeDoFilmeNaoRepeteComoEmMillennium() {
        Franchise millennium = new Franchise("Millennium");
        Movie f1 = filme("Millennium", 2011, 7.6, null, millennium);
        Movie f2 = filme("Millennium: A Garota na Teia de Aranha", 2018, 6.5, null, millennium);

        MovieGraph grafo = new MovieGraph(List.of(f1, f2));
        Entrada entrada = new Entrada(1L, List.of(reg(f1, 4.5, true, 2)),
                List.of(), null, List.of(), List.of());

        String exp = service.calcular(entrada, Ajustes.PADRAO, grafo).get(0).getExplanation();
        assertNotNull(exp);
        assertTrue(exp.contains("Millennium"), exp);
        assertFalse(exp.toLowerCase(Locale.ROOT).contains("como em millennium"),
                "Não deveria repetir mecanicamente 'como em Millennium': " + exp);
    }

    @Test
    void variaEstruturasEAberturasEntreCardsConsecutivosEEDeterministico() {
        Director scorsese = new Director("Martin Scorsese");
        Director fincher = new Director("David Fincher");
        Director villeneuve = new Director("Denis Villeneuve");
        Director miyazaki = new Director("Hayao Miyazaki");
        Director nolan = new Director("Christopher Nolan");
        Actor deNiro = new Actor("Robert De Niro");
        Actor pacino = new Actor("Al Pacino");
        Genre crime = new Genre("Crime");
        Genre drama = new Genre("Drama");
        Genre scifi = new Genre("Ficção científica");
        Genre animacao = new Genre("Animação");
        Genre misterio = new Genre("Mistério");

        Movie s1 = filme("Os Bons Companheiros", 1990, 8.5, scorsese, null, crime, drama);
        cast(s1, deNiro, RoleType.PROTAGONIST);
        Movie s2 = filme("Millennium", 2011, 7.5, fincher, null, crime, misterio);
        Movie s3 = filme("A Chegada", 2016, 7.9, villeneuve, null, scifi, drama);
        Movie s4 = filme("A Viagem de Chihiro", 2001, 8.5, miyazaki, null, animacao);
        Movie s5 = filme("Fogo Contra Fogo", 1995, 7.9, new Director("Michael Mann"), null, crime, drama);
        cast(s5, pacino, RoleType.PROTAGONIST);

        List<Movie> candidatos = List.of(
                filme("Taxi Driver", 1976, 8.2, scorsese, null, crime, drama),
                filme("Zodíaco", 2007, 7.6, fincher, null, crime, misterio),
                filme("Seven", 1995, 8.4, fincher, null, crime, misterio),
                filme("Blade Runner 2049", 2017, 7.6, villeneuve, null, scifi, drama),
                filme("Duna", 2021, 7.8, villeneuve, null, scifi),
                filme("Princesa Mononoke", 1997, 8.3, miyazaki, null, animacao),
                filme("O Castelo Animado", 2004, 8.4, miyazaki, null, animacao),
                filme("Ilha do Medo", 2010, 8.2, scorsese, null, misterio, drama),
                filme("O Grande Truque", 2006, 8.2, nolan, null, misterio, drama)
        );
        cast(candidatos.get(0), deNiro, RoleType.PROTAGONIST);
        cast(candidatos.get(8), pacino, RoleType.PROTAGONIST);

        List<Movie> catalogo = new ArrayList<>();
        catalogo.addAll(List.of(s1, s2, s3, s4, s5));
        catalogo.addAll(candidatos);
        MovieGraph grafo = new MovieGraph(catalogo);

        List<Registro> regs = List.of(
                reg(s1, 4.5, false, 1),
                reg(s2, 4.5, true, 2),
                reg(s3, 5.0, true, 3),
                reg(s4, 5.0, true, 40),
                reg(s5, 5.0, true, 60)
        );
        List<Favorito> favs = List.of(
                new Favorito(true, "Robert De Niro"),
                new Favorito(false, "David Fincher")
        );
        Entrada entrada = new Entrada(1L, regs, List.of(), null, favs, List.of());

        List<RecommendationResult> primeira = service.calcular(entrada, Ajustes.PADRAO, grafo);
        List<RecommendationResult> segunda = service.calcular(entrada, Ajustes.PADRAO, grafo);

        assertEquals(primeira.size(), segunda.size());
        System.out.println("=== AMOSTRA DE JUSTIFICATIVAS GERADAS ===");
        Set<String> textosUnicos = new HashSet<>();
        for (int i = 0; i < primeira.size(); i++) {
            RecommendationResult r = primeira.get(i);
            assertEquals(r.getExplanation(), segunda.get(i).getExplanation(), "Explicação deve ser determinística");
            assertNotNull(r.getExplanation());
            assertFalse(r.getExplanation().isBlank());
            assertTrue(r.getExplanation().length() <= 210, "Explicação concisa para card: " + r.getExplanation());
            textosUnicos.add(r.getExplanation());
            System.out.printf("%2d. %-22s -> %s%n", i + 1, r.getMovie().getTitle(), r.getExplanation());

            if (i > 0) {
                String anterior = primeira.get(i - 1).getExplanation();
                assertNotEquals(anterior, r.getExplanation(),
                        "Cards consecutivos não devem ter a mesma justificativa");
                assertNotEquals(primeirasPalavras(anterior, 3), primeirasPalavras(r.getExplanation(), 3),
                        "Cards consecutivos não devem começar com a mesma frase: [" + anterior + "] vs [" + r.getExplanation() + "]");
            }
        }
        assertEquals(primeira.size(), textosUnicos.size(), "Cada card deveria ter uma justificativa distinta");
    }

    private static String primeirasPalavras(String texto, int n) {
        String[] partes = texto.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(n, partes.length); i++) {
            if (i > 0) sb.append(' ');
            sb.append(partes[i].toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }

    @Test
    void explicadorNaoAlteraFilmesPontuacaoNemOrdem() {
        Director nolan = new Director("Christopher Nolan");
        Director villeneuve = new Director("Denis Villeneuve");
        Genre scifi = new Genre("Ficção científica");

        Movie seed = filme("A Origem", 2010, 8.4, nolan, null, scifi);
        Movie a = filme("Interestelar", 2014, 8.5, nolan, null, scifi);
        Movie b = filme("A Chegada", 2016, 7.9, villeneuve, null, scifi);

        MovieGraph grafo = new MovieGraph(List.of(seed, a, b));
        UserPreferences prefs = new UserPreferences();
        prefs.addLikedMovie(seed);
        List<RecommendationResult> brutos = new RecommendationEngine(grafo).recommend(prefs, 5);
        List<RecommendationResult> explicados = new RecommendationExplainer()
                .explicar(brutos, RecommendationExplainer.Contexto.VAZIO);

        assertEquals(brutos.size(), explicados.size());
        for (int i = 0; i < brutos.size(); i++) {
            assertEquals(brutos.get(i).getMovie(), explicados.get(i).getMovie());
            assertEquals(brutos.get(i).getScore(), explicados.get(i).getScore());
            assertEquals(brutos.get(i).getReasons(), explicados.get(i).getReasons());
            assertNotNull(explicados.get(i).getExplanation());
        }
    }
}

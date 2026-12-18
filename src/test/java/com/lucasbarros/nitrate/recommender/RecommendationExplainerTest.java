package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.*;
import com.lucasbarros.nitrate.graph.ConnectionType;
import com.lucasbarros.nitrate.graph.MovieGraph;
import com.lucasbarros.nitrate.recommender.ExplanationFactor.Chronology;
import com.lucasbarros.nitrate.recommender.RecommendationExplainer.Contexto;
import com.lucasbarros.nitrate.recommender.RecommendationExplainer.NivelSinal;
import com.lucasbarros.nitrate.recommender.hybrid.CandidatePool;
import com.lucasbarros.nitrate.recommender.hybrid.CandidatePool.AnchorHit;
import com.lucasbarros.nitrate.recommender.hybrid.HybridScorer;
import com.lucasbarros.nitrate.recommender.hybrid.KeywordTranslator;
import com.lucasbarros.nitrate.recommender.hybrid.MovieFeatures;
import com.lucasbarros.nitrate.recommender.hybrid.UserHistoryInput;
import com.lucasbarros.nitrate.recommender.hybrid.UserHistoryInput.ReviewSignal;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile;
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

    @Test
    void primeiroHomemPriorizaDiretorEAtorSobreKeywordAbstrata() {
        Movie candidato = filme("O Primeiro Homem", 2018, 7.3, new Director("Damien Chazelle"), null);
        // Mesmo que a keyword tivesse contribuição alta, DIRECTOR + ACTOR deve vencer
        List<ExplanationFactor> fatores = List.of(
                new ExplanationFactor(ConnectionType.DIRECTOR, "Damien Chazelle", 0.14,
                        List.of(10L), List.of("La La Land"), false, null, 2, Chronology.UNKNOWN),
                new ExplanationFactor(ConnectionType.KEYWORD_THEME, "obsessão", 0.12,
                        List.of(10L, 11L), List.of("La La Land", "Whiplash"), false, null, 2, Chronology.UNKNOWN),
                new ExplanationFactor(ConnectionType.ACTOR, "Ryan Gosling", 0.06,
                        List.of(10L, 12L), List.of("La La Land", "Blade Runner 2049"), false, RoleType.PROTAGONIST, 2, Chronology.UNKNOWN)
        );
        RecommendationResult bruto = new RecommendationResult(candidato, 0.42, List.of(), fatores);
        String exp = new RecommendationExplainer()
                .explicar(List.of(bruto), RecommendationExplainer.Contexto.VAZIO)
                .get(0).getExplanation();

        assertTrue(exp.contains("Damien Chazelle"), "Deveria citar o diretor: " + exp);
        assertTrue(exp.contains("Ryan Gosling"), "Deveria citar o ator: " + exp);
        assertTrue(exp.contains("La La Land"), "Deveria citar o filme em comum: " + exp);
        assertFalse(exp.startsWith("Obsessão"), "Não deveria abrir com substantivo abstrato solto: " + exp);
        assertTrue(exp.length() <= 210, "Deve caber no card: " + exp);
    }

    @Test
    void princesaMononokeCoLikedFracoNaoInventaConexaoComZodiacoNemCliches() {
        assertNull(KeywordTranslator.translateForExplanation("philosophical"),
                "Keyword vaga 'philosophical' não deve virar 'cinema reflexivo' na explicação");
        Movie candidato = filme("Princesa Mononoke", 1997, 8.3, new Director("Hayao Miyazaki"), null);
        // Apenas 2 usuários em comum -> não pode citar Zodíaco como relação direta
        List<ExplanationFactor> fatores = List.of(
                new ExplanationFactor(ConnectionType.CO_LIKED, null, 0.22,
                        List.of(99L), List.of("Zodíaco"), false, null, 2, Chronology.UNKNOWN)
        );
        RecommendationResult bruto = new RecommendationResult(candidato, 0.35, List.of(), fatores);
        String exp = new RecommendationExplainer()
                .explicar(List.of(bruto), RecommendationExplainer.Contexto.VAZIO)
                .get(0).getExplanation();

        String lower = exp.toLowerCase(Locale.ROOT);
        assertFalse(exp.contains("Zodíaco"), "Com apenas 2 usuários em comum não deve citar Zodíaco: " + exp);
        assertFalse(lower.contains("cinema reflexivo"), exp);
        assertFalse(lower.contains("fora do óbvio") || lower.contains("além do óbvio"), exp);
        assertFalse(lower.contains("aposta certeira"), exp);
        assertTrue(lower.contains("gosto") || lower.contains("histórico") || lower.contains("cinéfilos") || lower.contains("parecid"),
                "Deveria explicar honestamente como descoberta por perfis parecidos: " + exp);
    }

    @Test
    void batmanBeginsCapituloAnteriorNaoEDescritoComoSequenciaDireta() {
        Movie candidato = filme("Batman Begins", 2005, 7.7, new Director("Christopher Nolan"), new Franchise("O Cavaleiro das Trevas"));
        List<ExplanationFactor> fatores = List.of(
                new ExplanationFactor(ConnectionType.FRANCHISE, "O Cavaleiro das Trevas", 0.25,
                        List.of(50L), List.of("Batman: O Cavaleiro das Trevas"), false, null, 1, Chronology.BEFORE)
        );
        RecommendationExplainer explainer = new RecommendationExplainer();
        for (int idx = 0; idx < 10; idx++) {
            candidato.setId(1000L + idx);
            RecommendationResult bruto = new RecommendationResult(candidato, 0.50, List.of(), fatores);
            String exp = explainer.explicar(List.of(bruto), RecommendationExplainer.Contexto.VAZIO)
                    .get(0).getExplanation();
            String lower = exp.toLowerCase(Locale.ROOT);
            assertFalse(lower.contains("sequência direta") || lower.contains("continua a saga") || lower.contains("continua o universo"),
                    "Capítulo anterior não pode ser descrito como continuação: " + exp);
        }
    }

    @Test
    void naoMisturaSourceTitlesEntreAtorEKeyword() {
        Movie candidato = filme("Os Intocáveis", 1987, 7.8, new Director("Brian De Palma"), null);
        // De Niro está em Coringa e Fogo Contra Fogo; crime organizado está APENAS em Fogo Contra Fogo
        List<ExplanationFactor> fatores = List.of(
                new ExplanationFactor(ConnectionType.ACTOR, "Robert De Niro", 0.14,
                        List.of(1L, 2L), List.of("Coringa", "Fogo Contra Fogo"), false, RoleType.SUPPORTING, 2, Chronology.UNKNOWN),
                new ExplanationFactor(ConnectionType.KEYWORD_THEME, "crime organizado", 0.10,
                        List.of(2L), List.of("Fogo Contra Fogo"), false, null, 1, Chronology.UNKNOWN)
        );
        RecommendationResult bruto = new RecommendationResult(candidato, 0.30, List.of(), fatores);
        String exp = new RecommendationExplainer()
                .explicar(List.of(bruto), RecommendationExplainer.Contexto.VAZIO)
                .get(0).getExplanation();

        assertTrue(exp.contains("Robert De Niro"), exp);
        assertTrue(exp.contains("Fogo Contra Fogo"), exp);
        assertFalse(exp.contains("Coringa"),
                "Não deve atribuir 'crime organizado' a Coringa misturando sourceTitles: " + exp);
        assertFalse(exp.startsWith("Crime organizado com "), exp);
    }

    @Test
    void substantivoAbstratoNuncaAbreFraseSozinho() {
        assertFalse(KeywordTranslator.canOpenSentence("obsessão"));
        assertFalse(KeywordTranslator.canOpenSentence("traição"));
        assertTrue(KeywordTranslator.canOpenSentence("dramas policiais"));
        assertTrue(KeywordTranslator.canOpenSentence("dramas biográficos"));

        Movie candidato = filme("Hacker", 2015, 5.5, new Director("Michael Mann"), null);
        List<ExplanationFactor> fatores = List.of(
                new ExplanationFactor(ConnectionType.DIRECTOR, "Michael Mann", 0.15,
                        List.of(2L), List.of("Fogo Contra Fogo"), false, null, 1, Chronology.UNKNOWN),
                new ExplanationFactor(ConnectionType.KEYWORD_THEME, "obsessão", 0.08,
                        List.of(2L), List.of("Fogo Contra Fogo"), false, null, 1, Chronology.UNKNOWN)
        );
        RecommendationExplainer explainer = new RecommendationExplainer();
        for (int i = 0; i < 10; i++) {
            candidato.setId(2000L + i);
            String exp = explainer.explicar(
                    List.of(new RecommendationResult(candidato, 0.25, List.of(), fatores)),
                    RecommendationExplainer.Contexto.VAZIO).get(0).getExplanation();
            assertFalse(exp.startsWith("Obsessão com ") || exp.startsWith("Obsessão sob "),
                    "Não deve abrir frase com substantivo abstrato solto: " + exp);
        }
    }

    @Test
    void coLikedFracoComQuestionarioNaoCitaTituloDeOrigem() {
        Movie candidato = filme("Princesa Mononoke", 1997, 8.3, new Director("Hayao Miyazaki"), null);
        List<ExplanationFactor> fatores = List.of(
                new ExplanationFactor(ConnectionType.CO_LIKED, null, 0.25,
                        List.of(99L), List.of("Zodíaco"), false, null, 2, Chronology.UNKNOWN)
        );
        Contexto ctx = new Contexto(
                Map.of(99L, NivelSinal.ADOROU),
                null,
                Map.of(candidato.getId(), "animações marcantes")
        );
        String exp = new RecommendationExplainer()
                .explicar(List.of(new RecommendationResult(candidato, 0.35, List.of(), fatores)), ctx)
                .get(0).getExplanation();

        String lower = exp.toLowerCase(Locale.ROOT);
        assertFalse(exp.contains("Zodíaco"), "CO_LIKED com suporte 2 não pode citar título no caminho de questionário: " + exp);
        assertTrue(lower.contains("animações marcantes"), exp);
        assertTrue(lower.contains("gosto parecido") || lower.contains("perfis"), exp);
    }

    @Test
    void scoreCfFiltraAncorasComSuporteFracoEPreservaScoreELegacyReasons() {
        LocalDate hoje = LocalDate.now();
        Movie ancoraFraca = filme("Zodíaco", 2007, 7.7, new Director("David Fincher"), null, new Genre("Suspense"));
        ancoraFraca.setVoteCount(5000);
        Movie ancoraForte = filme("A Viagem de Chihiro", 2001, 8.5, new Director("Hayao Miyazaki"), null, new Genre("Animação"));
        ancoraForte.setVoteCount(5000);
        Movie candidato = filme("Nausicaä", 1984, 8.0, new Director("Outro Diretor"), null, new Genre("Fantasia"));
        candidato.setVoteCount(5000);

        MovieFeatures mfFraca = MovieFeatures.fromMovie(ancoraFraca, 10, 4.5, 10);
        MovieFeatures mfForte = MovieFeatures.fromMovie(ancoraForte, 10, 4.5, 10);
        MovieFeatures mfCand = MovieFeatures.fromMovie(candidato, 10, 4.5, 10);

        List<ReviewSignal> reviews = new ArrayList<>();
        reviews.add(new ReviewSignal(ancoraFraca.getId(), 5.0, true, false, hoje.minusDays(2), Instant.now()));
        reviews.add(new ReviewSignal(ancoraForte.getId(), 5.0, true, false, hoje.minusDays(5), Instant.now()));
        Map<Long, MovieFeatures> movieMap = new HashMap<>();
        movieMap.put(ancoraFraca.getId(), mfFraca);
        movieMap.put(ancoraForte.getId(), mfForte);
        // 3 filmes extras para atingir positiveMoviesCount >= 5 (peso CF >= 0.24 e score > MIN_RELEVANCE_SCORE)
        for (int i = 0; i < 3; i++) {
            Movie extra = filme("Extra " + i, 2010 + i, 7.5, new Director("Dir " + i), null, new Genre("Drama"));
            extra.setVoteCount(5000);
            movieMap.put(extra.getId(), MovieFeatures.fromMovie(extra, 5, 4.0, 5));
            reviews.add(new ReviewSignal(extra.getId(), 4.5, true, false, hoje.minusDays(10L + i), Instant.now()));
        }
        UserHistoryInput input = new UserHistoryInput(
                1L, reviews,
                List.of(), List.of(), List.of(), List.of(), List.of(), null
        );
        UserTasteProfile profile = UserTasteProfile.build(input, movieMap, Map.of(), hoje);
        HybridScorer scorer = new HybridScorer(null);

        // Caso misto: âncora fraca (2) tem similaridade maior que a forte (6)
        CandidatePool poolMisto = new CandidatePool(
                Map.of(candidato.getId(), mfCand),
                Map.of(candidato.getId(), List.of(
                        new AnchorHit(ancoraFraca.getId(), 0.95, 2),
                        new AnchorHit(ancoraForte.getId(), 0.70, 6)
                )),
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                Map.of(candidato.getId(), 10), 20, Map.of()
        );
        HybridScorer.ScoredCandidate scMisto = scorer.scoreAll(profile, poolMisto).get(0);
        ExplanationFactor cfMisto = scMisto.factors().stream()
                .filter(f -> f.type() == ConnectionType.CO_LIKED)
                .findFirst().orElseThrow();
        assertEquals(List.of("A Viagem de Chihiro"), cfMisto.sourceTitles(),
                "Âncora com suporte 2 não pode vazar junto com âncora de suporte 6");
        assertEquals(6, cfMisto.supportCount());
        String reasonsMisto = String.join(" | ", scMisto.legacyReasons());
        assertFalse(reasonsMisto.contains("Zodíaco"), reasonsMisto);
        assertTrue(reasonsMisto.contains("A Viagem de Chihiro"), reasonsMisto);

        // Mesmas similaridades, ambas fortes: score numérico precisa ser rigorosamente idêntico
        CandidatePool poolMesmaSim = new CandidatePool(
                Map.of(candidato.getId(), mfCand),
                Map.of(candidato.getId(), List.of(
                        new AnchorHit(ancoraFraca.getId(), 0.95, 8),
                        new AnchorHit(ancoraForte.getId(), 0.70, 6)
                )),
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                Map.of(candidato.getId(), 10), 20, Map.of()
        );
        HybridScorer.ScoredCandidate scMesmaSim = scorer.scoreAll(profile, poolMesmaSim).get(0);
        assertEquals(scMesmaSim.score(), scMisto.score(), 1e-12,
                "Filtrar âncoras de explicação não pode alterar o score");
        ExplanationFactor cfAmbos = scMesmaSim.factors().stream()
                .filter(f -> f.type() == ConnectionType.CO_LIKED)
                .findFirst().orElseThrow();
        assertEquals(6, cfAmbos.supportCount(), "supportCount deve refletir o suporte mínimo das âncoras expostas");

        // Caso apenas fraco: sem sourceTitles e legacyReasons neutro
        CandidatePool poolFraco = new CandidatePool(
                Map.of(candidato.getId(), mfCand),
                Map.of(candidato.getId(), List.of(new AnchorHit(ancoraFraca.getId(), 0.95, 2))),
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                Map.of(candidato.getId(), 10), 20, Map.of()
        );
        HybridScorer.ScoredCandidate scFraco = scorer.scoreAll(profile, poolFraco).get(0);
        ExplanationFactor cfFraco = scFraco.factors().stream()
                .filter(f -> f.type() == ConnectionType.CO_LIKED)
                .findFirst().orElseThrow();
        assertTrue(cfFraco.sourceTitles().isEmpty());
        assertEquals(2, cfFraco.supportCount());
        String reasonsFraco = String.join(" | ", scFraco.legacyReasons());
        assertFalse(reasonsFraco.contains("Zodíaco"), reasonsFraco);
        assertTrue(reasonsFraco.contains("gosto parecido"), reasonsFraco);
    }

    @Test
    void generoEDiretorSemSourceTitlesNaoUsamSeuHistoricoComoTitulo() {
        Movie candidato = filme("Blade Runner", 1982, 8.1, new Director("Ridley Scott"), null, new Genre("Ficção científica"));
        RecommendationExplainer explainer = new RecommendationExplainer();

        List<ExplanationFactor> genSemOrigem = List.of(
                new ExplanationFactor(ConnectionType.GENRE, "Drama", 0.20, List.of(), List.of(), false, null, 0, Chronology.UNKNOWN)
        );
        List<ExplanationFactor> dirSemOrigem = List.of(
                new ExplanationFactor(ConnectionType.DIRECTOR, "Ridley Scott", 0.20, List.of(), List.of(), false, null, 0, Chronology.UNKNOWN)
        );

        for (int i = 0; i < 8; i++) {
            candidato.setId(3000L + i);
            Contexto ctxQuiz = new Contexto(Map.of(), null, Map.of(candidato.getId(), "ficção científica densa"));
            String expGen = explainer.explicar(List.of(new RecommendationResult(candidato, 0.3, List.of(), genSemOrigem)), Contexto.VAZIO).get(0).getExplanation();
            String expGenQuiz = explainer.explicar(List.of(new RecommendationResult(candidato, 0.3, List.of(), genSemOrigem)), ctxQuiz).get(0).getExplanation();
            String expDirQuiz = explainer.explicar(List.of(new RecommendationResult(candidato, 0.3, List.of(), dirSemOrigem)), ctxQuiz).get(0).getExplanation();

            for (String exp : List.of(expGen, expGenQuiz, expDirQuiz)) {
                String lower = exp.toLowerCase(Locale.ROOT);
                assertFalse(lower.contains("como em seu histórico"), exp);
                assertFalse(lower.contains("títulos como seu histórico"), exp);
                assertFalse(lower.contains("se seu histórico"), exp);
                assertFalse(lower.contains("de seu histórico"), exp);
                assertFalse(lower.contains("próximo de seu histórico"), exp);
            }
        }
    }

    @Test
    void extraAtorApenasAssistidoNaoAfirmaQueUsuarioCurtiu() {
        Movie candidato = filme("O Primeiro Homem", 2018, 7.3, new Director("Damien Chazelle"), null);
        List<ExplanationFactor> fatores = List.of(
                new ExplanationFactor(ConnectionType.DIRECTOR, "Damien Chazelle", 0.14,
                        List.of(10L), List.of("La La Land"), false, null, 1, Chronology.UNKNOWN),
                new ExplanationFactor(ConnectionType.ACTOR, "Ryan Gosling", 0.08,
                        List.of(10L, 12L), List.of("La La Land", "Blade Runner 2049"), false, RoleType.PROTAGONIST, 2, Chronology.UNKNOWN)
        );
        Contexto ctx = new Contexto(
                Map.of(10L, NivelSinal.ADOROU, 12L, NivelSinal.ASSISTIU),
                null,
                Map.of()
        );
        String exp = new RecommendationExplainer()
                .explicar(List.of(new RecommendationResult(candidato, 0.42, List.of(), fatores)), ctx)
                .get(0).getExplanation();

        assertTrue(exp.contains("Damien Chazelle"), exp);
        assertTrue(exp.contains("Ryan Gosling"), exp);
        assertFalse(exp.contains("você também curtiu"), exp);
        assertFalse(exp.contains("Blade Runner 2049"), exp);
    }

    @Test
    void nomesLongosEmDiretorEAtorRespeitamLimiteTotalDaFrase() {
        String diretor = "Alejandro González Iñárritu";
        String ator = "Benedict Timothy Carlton Cumberbatch";
        Movie candidato = filme("Filme Teste", 2020, 7.5, new Director(diretor), null);
        List<ExplanationFactor> fatores = List.of(
                new ExplanationFactor(ConnectionType.DIRECTOR, diretor, 0.16,
                        List.of(1L), List.of("O Regresso: Uma História de Sobrevivência"), false, null, 1, Chronology.UNKNOWN),
                new ExplanationFactor(ConnectionType.ACTOR, ator, 0.10,
                        List.of(1L, 2L), List.of("O Regresso: Uma História de Sobrevivência", "O Jogo da Imitação"), false, RoleType.PROTAGONIST, 2, Chronology.UNKNOWN)
        );
        RecommendationExplainer explainer = new RecommendationExplainer();
        for (int i = 0; i < 8; i++) {
            candidato.setId(4000L + i);
            String exp = explainer.explicar(
                    List.of(new RecommendationResult(candidato, 0.40, List.of(), fatores)),
                    Contexto.VAZIO).get(0).getExplanation();
            assertTrue(exp.length() <= 210, "Frase excedeu 210 chars (" + exp.length() + "): " + exp);
        }
    }

    @Test
    void concordanciaPluralENeutraEmTemaGeneroEAtorSeparado() {
        RecommendationExplainer explainer = new RecommendationExplainer();

        Movie m1 = filme("Alien 3", 1992, 6.4, new Director("David Fincher"), null);
        List<ExplanationFactor> atorTemaSep = List.of(
                new ExplanationFactor(ConnectionType.ACTOR, "Sigourney Weaver", 0.15,
                        List.of(1L), List.of("Alien"), false, RoleType.PROTAGONIST, 1, Chronology.UNKNOWN),
                new ExplanationFactor(ConnectionType.KEYWORD_THEME, "ficção científica", 0.10,
                        List.of(2L), List.of("Duna"), false, null, 1, Chronology.UNKNOWN)
        );
        for (int i = 0; i < 10; i++) {
            m1.setId(5000L + i);
            String exp = explainer.explicar(List.of(new RecommendationResult(m1, 0.3, List.of(), atorTemaSep)), Contexto.VAZIO).get(0).getExplanation();
            assertFalse(exp.contains("visto em"), "Não deve usar flexão masculina fixa: " + exp);
        }

        List<ExplanationFactor> temaDuplo = List.of(
                new ExplanationFactor(ConnectionType.KEYWORD_THEME, "espionagem", 0.20,
                        List.of(1L, 2L), List.of("O Espião Que Sabia Demais", "Sicario"), false, null, 2, Chronology.UNKNOWN)
        );
        for (int i = 0; i < 12; i++) {
            m1.setId(6000L + i);
            String exp = explainer.explicar(List.of(new RecommendationResult(m1, 0.3, List.of(), temaDuplo)), Contexto.VAZIO).get(0).getExplanation();
            assertFalse(exp.contains(", título que você"), "Plural deveria usar 'títulos': " + exp);
        }

        List<ExplanationFactor> genQuizDuplo = List.of(
                new ExplanationFactor(ConnectionType.GENRE, "Drama", 0.20,
                        List.of(1L, 2L), List.of("Filme A", "Filme B"), false, null, 2, Chronology.UNKNOWN)
        );
        Contexto ctxQuiz = new Contexto(Map.of(1L, NivelSinal.QUESTIONARIO, 2L, NivelSinal.QUESTIONARIO), null, Map.of());
        for (int i = 0; i < 12; i++) {
            m1.setId(7000L + i);
            String exp = explainer.explicar(List.of(new RecommendationResult(m1, 0.3, List.of(), genQuizDuplo)), ctxQuiz).get(0).getExplanation();
            assertFalse(exp.contains(", título que você"), "Plural deveria usar 'títulos': " + exp);
        }
    }
}

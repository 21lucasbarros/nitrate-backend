package com.lucasbarros.nitrate.recommender.hybrid;

import com.lucasbarros.nitrate.entities.*;
import com.lucasbarros.nitrate.graph.MovieGraph;
import com.lucasbarros.nitrate.recommender.RecommendationEvaluator;
import com.lucasbarros.nitrate.recommender.RecommendationResult;
import com.lucasbarros.nitrate.recommender.hybrid.InMemoryCandidateSource.UserRatingEntry;
import com.lucasbarros.nitrate.recommender.hybrid.UserHistoryInput.FavoritePersonSignal;
import com.lucasbarros.nitrate.recommender.hybrid.UserHistoryInput.ReviewSignal;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile.FranchiseStatus;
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

/**
 * Testes abrangentes da arquitetura híbrida v3:
 * 1. Calibração pessoal de notas (avaliador exigente vs. generoso);
 * 2. Top 5 favoritos do perfil, rewatch e exclusão/sinal da watchlist;
 * 3. Inteligência de franquias (Fã cronológico vs. Seletivo vs. Rejeitada);
 * 4. Aversões aprendidas (feedback negativo estruturado por diretor/tema);
 * 5. Keywords temáticas + CF não óbvio + serendipidade controlada;
 * 6. Comparação direta v1 (Baseline) vs v2 (Fase 1) vs v3 (Híbrido) + benchmark em 20 mil filmes.
 */
class HybridRecommendationEngineTest {

    private final HybridRecommendationEngine engine = new HybridRecommendationEngine(null);
    private final RecommendationService legacyService = new RecommendationService();
    private long nextId = 1;
    private long nextKwId = 1;

    private Movie movie(String title, int year, double rating, int votes, Director dir, Franchise fran, Genre... genres) {
        Movie m = new Movie(title, year, rating, dir, fran);
        m.setId(nextId++);
        m.setVoteCount(votes);
        m.setQualityPrior(Movie.calcularQualityPrior(rating, votes));
        m.setReleaseDate(LocalDate.of(year, 6, 15));
        for (Genre g : genres) m.getGenres().add(g);
        return m;
    }

    private Keyword kw(String name) {
        long id = nextKwId++;
        Keyword k = new Keyword(10_000 + id, name);
        k.setId(id);
        return k;
    }

    private static void cast(Movie m, Actor a, RoleType role) {
        m.getCast().add(new MovieCast(m, a, role));
    }

    private static void addKw(Movie m, Keyword... kws) {
        m.getKeywords().addAll(List.of(kws));
    }

    private static ReviewSignal rev(Movie m, Double rating, boolean liked, boolean rewatch, int daysAgo) {
        return new ReviewSignal(m.getId(), rating, liked, rewatch, LocalDate.now().minusDays(daysAgo), Instant.now());
    }

    @Test
    void calibracaoPessoalDiferenciaAvaliadorExigenteDeGeneroso() {
        // Exigente (média 2.6): dar 3.5 é claramente acima da média pessoal
        double sigExigente = UserTasteProfile.computeCalibratedSignal(3.5, false, false, false, 2.6, 0.75);
        // Generoso (média 4.4): dar 3.5 é abaixo da média pessoal
        double sigGeneroso = UserTasteProfile.computeCalibratedSignal(3.5, false, false, false, 4.4, 0.75);

        assertTrue(sigExigente > 0.35, "3.5 para exigente deveria ser positivo forte: " + sigExigente);
        assertTrue(sigGeneroso < 0.0, "3.5 para generoso deveria ser negativo/morno: " + sigGeneroso);
        assertTrue(sigExigente > sigGeneroso + 0.5);
    }

    @Test
    void favoritosDoPerfilERewatchGuiamRecomendacoesEWatchlistNaoRepete() {
        Genre scifi = new Genre("Ficção científica");
        Genre drama = new Genre("Drama");
        Director villeneuve = new Director("Denis Villeneuve");
        Director garland = new Director("Alex Garland");

        Movie bladeRunner = movie("Blade Runner 2049", 2017, 7.6, 13000, villeneuve, null, scifi, drama);
        Movie chegada = movie("A Chegada", 2016, 7.9, 17000, villeneuve, null, scifi, drama);
        Movie duna = movie("Duna", 2021, 7.8, 12000, villeneuve, null, scifi);
        Movie sicario = movie("Sicario", 2015, 7.4, 8500, villeneuve, null, drama);
        Movie exMachina = movie("Ex Machina", 2014, 7.6, 13000, garland, null, scifi, drama);

        Keyword kwPhilosophical = kw("philosophical");
        Keyword kwAi = kw("artificial intelligence");
        addKw(bladeRunner, kwPhilosophical, kwAi);
        addKw(chegada, kwPhilosophical);
        addKw(exMachina, kwPhilosophical, kwAi);

        InMemoryCandidateSource source = new InMemoryCandidateSource(List.of(bladeRunner, chegada, duna, sicario, exMachina));
        // Usuário colocou Blade Runner 2049 no Top 5 favoritos do perfil (sem review) e Sicario na watchlist
        UserHistoryInput input = new UserHistoryInput(
                1L,
                List.of(rev(chegada, 4.5, true, true, 10)),
                List.of(bladeRunner.getId()),
                List.of(),
                List.of(sicario.getId()),
                List.of(),
                List.of(),
                null
        );

        List<RecommendationResult> recs = engine.recommend(input, source, 12, null);
        List<Long> ids = recs.stream().map(r -> r.getMovie().getId()).toList();

        assertFalse(ids.contains(bladeRunner.getId()), "Favorito do perfil já foi visto");
        assertFalse(ids.contains(sicario.getId()), "Filme já na watchlist não deve duplicar na recomendação");
        assertTrue(ids.contains(exMachina.getId()), "Keywords filosófico/IA do favorito devem puxar Ex Machina: " + ids);
        assertTrue(ids.contains(duna.getId()), "Diretor recorrente (Villeneuve) deve puxar Duna");
    }

    @Test
    void inteligenciaDeFranquiaDistingueFaCronologicoDeSeletivoERejeitado() {
        Genre scifi = new Genre("Ficção científica");
        Genre acao = new Genre("Ação");
        Franchise dunaSaga = new Franchise("Duna");
        dunaSaga.setId(1L);
        Franchise sagaMista = new Franchise("Saga Mista");
        sagaMista.setId(2L);
        Franchise sagaOdiada = new Franchise("Saga Odiada");
        sagaOdiada.setId(3L);

        Movie duna1 = movie("Duna: Parte Um", 2021, 7.8, 12000, new Director("Denis Villeneuve"), dunaSaga, scifi);
        Movie duna2 = movie("Duna: Parte Dois", 2024, 8.2, 6000, new Director("Denis Villeneuve"), dunaSaga, scifi);
        Movie duna3 = movie("Duna: Messias", 2025, 8.0, 4000, new Director("Denis Villeneuve"), dunaSaga, scifi);
        Movie duna4 = movie("Duna: Filhos", 2026, 7.8, 3000, new Director("Denis Villeneuve"), dunaSaga, scifi);
        duna4.setReleaseDate(LocalDate.now().minusDays(10));

        Movie mista1 = movie("Mista 1", 2010, 7.5, 5000, new Director("Dir M1"), sagaMista, acao);
        Movie mista2 = movie("Mista 2", 2012, 5.5, 4000, new Director("Dir M2"), sagaMista, acao);
        Movie mista3 = movie("Mista 3", 2014, 6.2, 4000, new Director("Dir M3"), sagaMista, acao);

        Movie odiada1 = movie("Odiada 1", 2015, 5.8, 3000, new Director("Dir O1"), sagaOdiada, acao);
        Movie odiada2 = movie("Odiada 2", 2017, 5.5, 3000, new Director("Dir O2"), sagaOdiada, acao);
        Movie odiada3 = movie("Odiada 3", 2019, 6.0, 3000, new Director("Dir O3"), sagaOdiada, acao);

        List<Movie> all = List.of(duna1, duna2, duna3, duna4, mista1, mista2, mista3, odiada1, odiada2, odiada3);
        InMemoryCandidateSource source = new InMemoryCandidateSource(all);

        UserHistoryInput input = new UserHistoryInput(
                1L,
                List.of(
                        rev(duna1, 4.5, true, false, 120),
                        rev(duna2, 5.0, true, false, 15),
                        rev(mista1, 4.5, true, false, 90),
                        rev(mista2, 1.5, false, false, 80),
                        rev(odiada1, 1.0, false, false, 60),
                        rev(odiada2, 1.5, false, false, 50)
                ),
                List.of(), List.of(), List.of(), List.of(), List.of(), null
        );

        Map<Long, MovieFeatures> feats = source.loadMovieFeatures(all.stream().map(Movie::getId).toList());
        UserTasteProfile profile = UserTasteProfile.build(input, feats, source.genreIdf(), LocalDate.now());

        assertEquals(FranchiseStatus.FAN, profile.franchiseAffinity("id:1").status());
        assertEquals(FranchiseStatus.SELECTIVE, profile.franchiseAffinity("id:2").status());
        assertEquals(FranchiseStatus.REJECTED, profile.franchiseAffinity("id:3").status());

        List<RecommendationResult> recs = engine.recommend(input, source, 10, null);
        List<Movie> movies = recs.stream().map(RecommendationResult::getMovie).toList();
        assertFalse(movies.isEmpty());
        assertEquals(duna3.getId(), movies.get(0).getId(), "Próximo capítulo cronológico da saga favorita deve liderar");
        assertTrue(movies.stream().noneMatch(m -> m.getId().equals(odiada3.getId())),
                "Franquia rejeitada não deveria entrar nas recomendações");
    }

    @Test
    void aversaoAprendidaPenalizaDiretorETemaRejeitadosConsistemente() {
        Genre terror = new Genre("Terror");
        Genre misterio = new Genre("Mistério");
        Genre crime = new Genre("Crime");
        Keyword kwJumpScare = kw("jump scare");
        Keyword kwInvestigation = kw("detective investigation");

        Director ruim = new Director("Diretor Repetitivo");
        Director bom = new Director("David Fincher");

        Movie r1 = movie("Terror Ruim 1", 2018, 5.8, 2000, ruim, null, terror, misterio);
        Movie r2 = movie("Terror Ruim 2", 2019, 5.7, 2000, ruim, null, terror, misterio);
        Movie r3 = movie("Terror Ruim 3", 2020, 5.6, 2000, ruim, null, terror, misterio);
        addKw(r1, kwJumpScare);
        addKw(r2, kwJumpScare);
        addKw(r3, kwJumpScare);

        Movie curtido = movie("Zodíaco", 2007, 7.6, 10000, bom, null, crime, misterio);
        addKw(curtido, kwInvestigation);

        // Candidatos: um do diretor/tema odiado e um de investigação criminal
        Movie candRuim = movie("Terror Ruim 4", 2022, 6.2, 2000, ruim, null, terror, misterio);
        addKw(candRuim, kwJumpScare);
        Movie candBom = movie("Memórias de um Assassino", 2003, 8.1, 4000, new Director("Bong Joon-ho"), null, crime, misterio);
        addKw(candBom, kwInvestigation);

        List<Movie> all = List.of(r1, r2, r3, curtido, candRuim, candBom);
        InMemoryCandidateSource source = new InMemoryCandidateSource(all);
        UserHistoryInput input = new UserHistoryInput(
                1L,
                List.of(
                        rev(curtido, 5.0, true, false, 5),
                        rev(r1, 1.5, false, false, 30),
                        rev(r2, 1.0, false, false, 20),
                        rev(r3, 1.5, false, false, 10)
                ),
                List.of(), List.of(), List.of(), List.of(), List.of(), null
        );

        List<RecommendationResult> recs = engine.recommend(input, source, 5, null);
        assertFalse(recs.isEmpty());
        assertEquals(candBom.getId(), recs.get(0).getMovie().getId(),
                "Filme de investigação deve vencer com folga o filme do diretor/subgênero odiado");
        if (recs.size() > 1) {
            assertTrue(recs.get(0).getScore() > recs.get(1).getScore() * 2.0);
        }
    }

    @Test
    void filmeObscuroComPoucosVotosNaoVenceClassicoAclamado() {
        Director nolan = new Director("Christopher Nolan");
        Genre scifi = new Genre("Ficção científica");

        Movie visto = movie("A Origem", 2010, 8.4, 35000, nolan, null, scifi);
        Movie doisVotos = movie("Curta 2 Votos", 2020, 9.5, 2, nolan, null, scifi);
        Movie trintaVotos = movie("Curta 30 Votos", 2020, 9.5, 30, nolan, null, scifi);
        Movie classico = movie("Interestelar", 2014, 8.5, 34000, nolan, null, scifi);

        InMemoryCandidateSource source = new InMemoryCandidateSource(List.of(visto, doisVotos, trintaVotos, classico));
        UserHistoryInput input = new UserHistoryInput(
                1L, List.of(rev(visto, 5.0, true, false, 3)),
                List.of(), List.of(), List.of(), List.of(), List.of(), null);

        List<RecommendationResult> recs = engine.recommend(input, source, 5, null);
        assertEquals(2, recs.size(), "Curta com 2 votos deve ser filtrado; restam Interestelar e Curta 30 Votos");
        assertEquals(classico.getId(), recs.get(0).getMovie().getId(),
                "Qualidade bayesiana deve colocar Interestelar (34k votos) acima de curta com 30 votos nota 9.5");
    }

    @Test
    void comparacaoV1V2V3CenarioPerfilRealEBenchmark20MilFilmes() {
        Genre crime = new Genre("Crime");
        Genre drama = new Genre("Drama");
        Genre thriller = new Genre("Suspense");
        Genre misterio = new Genre("Mistério");
        Genre acao = new Genre("Ação");
        Genre scifi = new Genre("Ficção científica");
        Genre animacao = new Genre("Animação");
        Genre faroeste = new Genre("Faroeste");

        Keyword kwNeoNoir = kw("neo-noir");
        Keyword kwObsession = kw("obsession");
        Keyword kwPhilosophical = kw("philosophical");

        Director scorsese = new Director("Martin Scorsese");
        Director mann = new Director("Michael Mann");
        Director fincher = new Director("David Fincher");
        Director lumet = new Director("Sidney Lumet");
        Director leone = new Director("Sergio Leone");
        Director villeneuve = new Director("Denis Villeneuve");
        Director miyazaki = new Director("Hayao Miyazaki");
        Director bong = new Director("Bong Joon-ho");
        Director gilroy = new Director("Dan Gilroy");
        Director garland = new Director("Alex Garland");

        Actor deNiro = new Actor("Robert De Niro");
        Actor pacino = new Actor("Al Pacino");
        Actor diCaprio = new Actor("Leonardo DiCaprio");
        Actor gyllenhaal = new Actor("Jake Gyllenhaal");
        Actor cruise = new Actor("Tom Cruise");
        Actor pitt = new Actor("Brad Pitt");
        Actor eastwood = new Actor("Clint Eastwood");

        Movie bons = movie("Os Bons Companheiros", 1990, 8.5, 13000, scorsese, null, crime, drama);
        cast(bons, deNiro, RoleType.PROTAGONIST);
        Movie fogo = movie("Fogo Contra Fogo", 1995, 7.9, 7500, mann, null, crime, drama, acao);
        cast(fogo, deNiro, RoleType.PROTAGONIST);
        cast(fogo, pacino, RoleType.PROTAGONIST);
        addKw(fogo, kwNeoNoir, kwObsession);
        Movie millennium = movie("Millennium", 2011, 7.4, 7000, fincher, null, thriller, misterio, crime);
        addKw(millennium, kwObsession);
        Movie chegada = movie("A Chegada", 2016, 7.9, 17000, villeneuve, null, scifi, drama);
        addKw(chegada, kwPhilosophical);
        Movie chihiro = movie("A Viagem de Chihiro", 2001, 8.5, 16000, miyazaki, null, animacao);
        Movie punhado = movie("Por um Punhado de Dólares", 1964, 7.8, 4200, leone, null, faroeste);
        cast(punhado, eastwood, RoleType.PROTAGONIST);
        Movie duasFaces = movie("As Duas Faces da Lei", 2008, 6.0, 1400, new Director("Jon Avnet"), null, crime, thriller);
        cast(duasFaces, deNiro, RoleType.PROTAGONIST);
        cast(duasFaces, pacino, RoleType.PROTAGONIST);

        // Candidatos fortes e diversificados + candidatos fracos da bolha De Niro
        Movie taxiDriver = movie("Taxi Driver", 1976, 8.2, 12000, scorsese, null, crime, drama);
        cast(taxiDriver, deNiro, RoleType.PROTAGONIST);
        addKw(taxiDriver, kwNeoNoir, kwObsession);
        Movie irlandes = movie("O Irlandês", 2019, 7.6, 6800, scorsese, null, crime, drama);
        cast(irlandes, deNiro, RoleType.PROTAGONIST);
        cast(irlandes, pacino, RoleType.PROTAGONIST);
        Movie onibus = movie("O Sequestro do Ônibus 657", 2015, 6.0, 900, new Director("Scott Mann"), null, crime, acao, thriller);
        cast(onibus, deNiro, RoleType.PROTAGONIST);
        Movie colateral = movie("Colateral", 2004, 7.2, 5500, mann, null, crime, drama, thriller);
        cast(colateral, cruise, RoleType.PROTAGONIST);
        addKw(colateral, kwNeoNoir);
        Movie zodiaco = movie("Zodíaco", 2007, 7.5, 10000, fincher, null, crime, misterio, thriller);
        cast(zodiaco, gyllenhaal, RoleType.PROTAGONIST);
        addKw(zodiaco, kwObsession);
        Movie seven = movie("Seven", 1995, 8.4, 21000, fincher, null, crime, misterio, thriller);
        cast(seven, pitt, RoleType.PROTAGONIST);
        Movie memorias = movie("Memórias de um Assassino", 2003, 8.1, 3800, bong, null, crime, drama, thriller);
        addKw(memorias, kwObsession);
        Movie abutre = movie("O Abutre", 2014, 7.7, 10500, gilroy, null, crime, drama, thriller);
        cast(abutre, gyllenhaal, RoleType.PROTAGONIST);
        addKw(abutre, kwNeoNoir, kwObsession);
        Movie bladeRunner = movie("Blade Runner 2049", 2017, 7.6, 13000, villeneuve, null, scifi, drama);
        addKw(bladeRunner, kwPhilosophical, kwNeoNoir);
        Movie exMachina = movie("Ex Machina", 2014, 7.6, 13000, garland, null, scifi, drama);
        addKw(exMachina, kwPhilosophical);
        Movie mononoke = movie("Princesa Mononoke", 1997, 8.3, 8000, miyazaki, null, animacao);
        Movie tresHomens = movie("Três Homens em Conflito", 1966, 8.5, 8600, leone, null, faroeste);
        cast(tresHomens, eastwood, RoleType.PROTAGONIST);
        Movie umDiaDeCao = movie("Um Dia de Cão", 1975, 8.0, 3000, lumet, null, crime, drama);
        cast(umDiaDeCao, pacino, RoleType.PROTAGONIST);
        Movie clubeDaLuta = movie("Clube da Luta", 1999, 8.4, 29000, fincher, null, drama, thriller);
        cast(clubeDaLuta, pitt, RoleType.PROTAGONIST);
        Movie casteloAnimado = movie("O Castelo Animado", 2004, 8.4, 9800, miyazaki, null, animacao);

        List<Movie> catalog = new ArrayList<>(List.of(
                bons, fogo, millennium, chegada, chihiro, punhado, duasFaces,
                taxiDriver, irlandes, onibus, colateral, zodiaco, seven, memorias,
                abutre, bladeRunner, exMachina, mononoke, tresHomens, umDiaDeCao,
                clubeDaLuta, casteloAnimado
        ));
        // Simula 20.000 filmes extras no catálogo (incluindo milhares de Dramas) para validar O(1) do v3!
        Random rnd = new Random(42);
        List<Genre> extraGenres = List.of(drama, crime, thriller, scifi, acao, animacao, faroeste, misterio);
        for (int i = 0; i < 20_000; i++) {
            catalog.add(movie("Catálogo Extra " + i, 1980 + rnd.nextInt(45), 5.2 + rnd.nextDouble() * 2.0,
                    80 + rnd.nextInt(300), new Director("Dir Extra " + (i % 4000)), null,
                    drama, extraGenres.get(rnd.nextInt(extraGenres.size()))));
        }

        // Sinais colaborativos realistas (outros usuários com gosto parecido curtiram Memórias + O Abutre + Ex Machina)
        List<UserRatingEntry> cfEntries = new ArrayList<>();
        for (long u = 10; u <= 15; u++) {
            cfEntries.add(new UserRatingEntry(u, millennium.getId(), 0.85));
            cfEntries.add(new UserRatingEntry(u, fogo.getId(), 0.90));
            cfEntries.add(new UserRatingEntry(u, memorias.getId(), 0.95));
            cfEntries.add(new UserRatingEntry(u, abutre.getId(), 0.90));
            cfEntries.add(new UserRatingEntry(u, chegada.getId(), 0.85));
            cfEntries.add(new UserRatingEntry(u, exMachina.getId(), 0.90));
        }

        InMemoryCandidateSource sourceV3 = new InMemoryCandidateSource(catalog, cfEntries);
        UserHistoryInput inputV3 = new UserHistoryInput(
                1L,
                List.of(
                        rev(fogo, 5.0, true, true, 2),
                        rev(bons, 4.5, true, false, 4),
                        rev(millennium, 4.5, true, false, 6),
                        rev(duasFaces, 1.5, false, false, 8),
                        rev(chegada, 5.0, true, false, 50),
                        rev(chihiro, 5.0, true, false, 70),
                        rev(punhado, 4.5, true, false, 110)
                ),
                List.of(bons.getId(), chegada.getId(), chihiro.getId()),
                List.of(
                        new FavoritePersonSignal(true, 380L, "Robert De Niro", 1),
                        new FavoritePersonSignal(false, 7467L, "David Fincher", 1)
                ),
                List.of(),
                List.of(),
                List.of(),
                null
        );

        // Compara também com o grafo legado v2 nos mesmos dados
        MovieGraph legacyGraph = new MovieGraph(catalog);
        Entrada entradaLegada = new Entrada(
                1L,
                List.of(
                        new Registro(fogo.getId(), 5.0, true, LocalDate.now().minusDays(2), Instant.now()),
                        new Registro(bons.getId(), 4.5, true, LocalDate.now().minusDays(4), Instant.now()),
                        new Registro(millennium.getId(), 4.5, true, LocalDate.now().minusDays(6), Instant.now()),
                        new Registro(duasFaces.getId(), 1.5, false, LocalDate.now().minusDays(8), Instant.now()),
                        new Registro(chegada.getId(), 5.0, true, LocalDate.now().minusDays(50), Instant.now()),
                        new Registro(chihiro.getId(), 5.0, true, LocalDate.now().minusDays(70), Instant.now()),
                        new Registro(punhado.getId(), 4.5, true, LocalDate.now().minusDays(110), Instant.now())
                ),
                List.of(), null,
                List.of(new Favorito(true, "Robert De Niro"), new Favorito(false, "David Fincher")),
                List.of()
        );

        // Aquecimento JIT
        for (int i = 0; i < 3; i++) {
            engine.recommend(inputV3, sourceV3, 12, 1L);
            legacyService.calcular(entradaLegada, Ajustes.PADRAO, legacyGraph);
        }

        long t0Legacy = System.nanoTime();
        List<RecommendationResult> resV2 = legacyService.calcular(entradaLegada, Ajustes.PADRAO, legacyGraph);
        long msV2 = (System.nanoTime() - t0Legacy) / 1_000_000;

        long t0V3 = System.nanoTime();
        List<RecommendationResult> resV3 = engine.recommend(inputV3, sourceV3, 12, 1L);
        long msV3 = (System.nanoTime() - t0V3) / 1_000_000;

        List<Movie> filmesV3 = resV3.stream().map(RecommendationResult::getMovie).toList();
        double ildV3 = RecommendationEvaluator.calcularIld(filmesV3, legacyGraph, null);
        int maxAtorV3 = RecommendationEvaluator.maxMesmoAtorPrincipal(filmesV3);
        int maxDirV3 = RecommendationEvaluator.maxMesmoDiretor(filmesV3);

        System.out.println("=== COMPARAÇÃO 20 MIL FILMES: Fase 1 (v2) vs Híbrido (v3) ===");
        System.out.printf("v2 (MovieGraph) : %d ms | Lista=%s%n", msV2, resV2.stream().map(r -> r.getMovie().getTitle()).toList());
        System.out.printf("v3 (Híbrido)    : %d ms | ILD=%.4f | MaxAtor=%d | MaxDir=%d | Lista=%s%n",
                msV3, ildV3, maxAtorV3, maxDirV3, filmesV3.stream().map(Movie::getTitle).toList());
        for (int i = 0; i < resV3.size(); i++) {
            RecommendationResult r = resV3.get(i);
            System.out.printf("  %2d. %-26s (%.3f) -> %s%n", i + 1, r.getMovie().getTitle(), r.getScore(), r.getExplanation());
        }

        assertEquals(12, resV3.size());
        assertTrue(maxAtorV3 <= 2, "Não deve concentrar mais de 2 filmes no mesmo ator principal: " + maxAtorV3);
        assertTrue(maxDirV3 <= 2, "Não deve concentrar mais de 2 filmes no mesmo diretor: " + maxDirV3);
        assertTrue(filmesV3.stream().noneMatch(m -> m.getTitle().startsWith("Catálogo Extra")),
                "Nenhum filme genérico de Drama deveria entrar no Top 12: " + filmesV3);
        assertTrue(filmesV3.stream().noneMatch(m -> m.getId().equals(onibus.getId())),
                "Filme fraco do De Niro (Ônibus 657) não deveria superar obras fortes");
        // Descoberta não óbvia (diretor inédito para o usuário: Bong Joon-ho, Dan Gilroy ou Alex Garland)
        boolean temDescobertaNaoObvia = filmesV3.stream().anyMatch(m ->
                m.getId().equals(memorias.getId()) || m.getId().equals(abutre.getId()) || m.getId().equals(exMachina.getId()));
        assertTrue(temDescobertaNaoObvia, "Híbrido v3 deveria trazer descobertas não óbvias via CF/Keywords: " + filmesV3);
        assertTrue(msV3 <= Math.max(25, msV2), "v3 sem scan de Drama deve ser muito rápido (" + msV3 + " ms vs " + msV2 + " ms)");
    }

    @Test
    void naoPreencheVagasComFilmesFracosParaAtingirLimiteFixo() {
        Genre scifi = new Genre("Ficção científica");
        Genre comedia = new Genre("Comédia");
        Director villeneuve = new Director("Denis Villeneuve");

        Movie visto = movie("A Chegada", 2016, 7.9, 17000, villeneuve, null, scifi);
        Movie bom1 = movie("Duna", 2021, 7.8, 12000, villeneuve, null, scifi);
        Movie bom2 = movie("Blade Runner 2049", 2017, 7.6, 13000, villeneuve, null, scifi);

        List<Movie> catalog = new ArrayList<>(List.of(visto, bom1, bom2));
        for (int i = 0; i < 30; i++) {
            catalog.add(movie("Comédia Aleatória " + i, 2010, 5.1, 200, new Director("Outro " + i), null, comedia));
        }

        InMemoryCandidateSource source = new InMemoryCandidateSource(catalog);
        UserHistoryInput input = new UserHistoryInput(
                1L, List.of(rev(visto, 5.0, true, false, 3)),
                List.of(), List.of(), List.of(), List.of(), List.of(), null);

        List<RecommendationResult> recs = engine.recommend(input, source, 12, null);
        assertEquals(2, recs.size(), "Deve retornar apenas os 2 filmes realmente relevantes, sem preencher até 12 com lixo");
        assertTrue(recs.stream().noneMatch(r -> r.getMovie().getTitle().startsWith("Comédia Aleatória")));
    }

    @Test
    void bloqueiaFilmesSemNotaOuSemVotosETraduzKeywordsSemVazarIngles() {
        Genre crime = new Genre("Crime");
        Director fincher = new Director("David Fincher");
        Franchise knives = new Franchise("Entre Facas e Segredos: Coleção");
        knives.setId(99L);

        Movie visto = movie("Zodíaco", 2007, 7.6, 10000, fincher, null, crime);
        Movie vistoKnives = movie("Entre Facas e Segredos", 2019, 7.8, 12000, new Director("Rian Johnson"), knives, crime);
        Movie naoEstreado = movie("Projeto Futuro 2026", LocalDate.now().getYear(), 0.0, 0, fincher, null, crime);
        Movie poucosVotos = movie("Filme Sem Votos", 2025, 8.5, 5, fincher, null, crime);
        Movie bomFincher = movie("Seven", 1995, 8.4, 21000, fincher, null, crime);
        Movie glassOnion = movie("Glass Onion", 2022, 7.1, 6000, new Director("Rian Johnson"), knives, crime);

        Keyword kwNoise1 = kw("los angeles, california");
        Keyword kwNoise2 = kw("complex");
        Keyword kwObsession = kw("obsession");
        addKw(visto, kwNoise1, kwNoise2, kwObsession);
        addKw(bomFincher, kwNoise1, kwNoise2, kwObsession);
        addKw(naoEstreado, kwNoise1, kwObsession);

        InMemoryCandidateSource source = new InMemoryCandidateSource(
                List.of(visto, vistoKnives, naoEstreado, poucosVotos, bomFincher, glassOnion));
        UserHistoryInput input = new UserHistoryInput(
                1L,
                List.of(rev(visto, 5.0, true, false, 3), rev(vistoKnives, 4.5, true, false, 10)),
                List.of(), List.of(), List.of(), List.of(), List.of(), null);

        List<RecommendationResult> recs = engine.recommend(input, source, 10, null);
        List<Long> ids = recs.stream().map(r -> r.getMovie().getId()).toList();

        assertFalse(ids.contains(naoEstreado.getId()), "Filme com nota 0/sem votos não deve ser recomendado");
        assertFalse(ids.contains(poucosVotos.getId()), "Filme com menos de 25 votos sem avaliações no Nitrate não deve entrar");
        assertTrue(ids.contains(bomFincher.getId()));
        assertTrue(ids.contains(glassOnion.getId()));

        for (RecommendationResult r : recs) {
            String exp = r.getExplanation().toLowerCase(Locale.ROOT);
            assertFalse(exp.contains("los angeles"), "Keyword geográfica não deve vazar: " + exp);
            assertFalse(exp.contains("complex"), "Keyword ruído não deve vazar: " + exp);
            assertFalse(exp.contains("obsession"), "Keyword em inglês deve ser traduzida para pt-BR: " + exp);
            assertFalse(exp.contains("coleção"), "Sufixo ': Coleção' deve ser limpo da franquia: " + exp);
        }
    }
}

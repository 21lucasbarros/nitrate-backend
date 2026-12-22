package com.lucasbarros.nitrate.recommender.hybrid;

import com.lucasbarros.nitrate.entities.Director;
import com.lucasbarros.nitrate.entities.Genre;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.recommender.hybrid.UserHistoryInput.ReviewSignal;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile.Anchor;
import com.lucasbarros.nitrate.taste.TasteMatcher.Preferencias;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * O pré-cálculo de conteúdo (canal 1) passou a cobrir só as sementes: filmes com review, Top 5
 * favoritos e sementes do questionário. Estes testes provam que isso não muda o que a recomendação
 * lê: o canal 1 só é consultado pelas âncoras do perfil, e toda âncora é uma semente.
 *
 * Antes: o canal 1 existia (com o tempo) para qualquer filme sujo. Depois: só para sementes. Se as
 * âncoras estão sempre contidas nas sementes, as linhas lidas são as mesmas nos dois casos.
 */
class SementesDoConteudoTest {

    private long nextId = 1;
    private final LocalDate hoje = LocalDate.now();

    private Movie movie(String title, int year, Director dir, Genre... genres) {
        Movie m = new Movie(title, year, 7.5, dir, null);
        m.setId(nextId++);
        m.setVoteCount(5000);
        m.setQualityPrior(Movie.calcularQualityPrior(7.5, 5000));
        m.setReleaseDate(LocalDate.of(year, 6, 15));
        for (Genre g : genres) m.getGenres().add(g);
        return m;
    }

    private ReviewSignal rev(Movie m, Double rating, boolean liked, int daysAgo) {
        return new ReviewSignal(m.getId(), rating, liked, false, hoje.minusDays(daysAgo), Instant.now());
    }

    /** o que SEMENTES_SUJAS_SQL chama de semente, na mesma definição: reviews, favoritos e questionário */
    private static Set<Long> sementes(UserHistoryInput input) {
        Set<Long> s = new HashSet<>();
        input.reviews().forEach(r -> s.add(r.movieId()));
        s.addAll(input.favoriteFilmIds());
        s.addAll(input.quizSeedMovieIds());
        return s;
    }

    private record Cenario(String nome, UserHistoryInput input) {}

    private List<Movie> acervo;
    private List<Cenario> cenarios() {
        Genre scifi = new Genre("Ficção científica");
        Genre drama = new Genre("Drama");
        Genre terror = new Genre("Terror");
        Director villeneuve = new Director("Denis Villeneuve");
        Director carpenter = new Director("John Carpenter");
        Director garland = new Director("Alex Garland");

        Movie chegada = movie("A Chegada", 2016, villeneuve, scifi, drama);
        Movie duna = movie("Duna", 2021, villeneuve, scifi);
        Movie sicario = movie("Sicario", 2015, villeneuve, drama);
        Movie halloween = movie("Halloween", 1978, carpenter, terror);
        Movie aCoisa = movie("O Enigma de Outro Mundo", 1982, carpenter, terror, scifi);
        Movie exMachina = movie("Ex Machina", 2014, garland, scifi, drama);
        Movie aniquilacao = movie("Aniquilação", 2018, garland, scifi, terror);
        Movie bladeRunner = movie("Blade Runner 2049", 2017, villeneuve, scifi, drama);
        acervo = List.of(chegada, duna, sicario, halloween, aCoisa, exMachina, aniquilacao, bladeRunner);

        return List.of(
                // histórico variado: notas altas, baixas, curtida, mais watchlist e dispensado (que não viram âncora)
                new Cenario("historico variado", new UserHistoryInput(1L,
                        List.of(rev(chegada, 5.0, true, 10), rev(duna, 4.5, false, 40), rev(sicario, 2.0, false, 60),
                                rev(halloween, 4.0, true, 90), rev(aCoisa, 1.5, false, 120)),
                        List.of(), List.of(), List.of(exMachina.getId(), aniquilacao.getId()), List.of(bladeRunner.getId()),
                        List.of(), null)),
                // só favoritos do perfil, sem nenhuma review
                new Cenario("so favoritos", new UserHistoryInput(2L,
                        List.of(), List.of(chegada.getId(), aCoisa.getId()), List.of(), List.of(duna.getId()), List.of(),
                        List.of(), null)),
                // usuário novo: só o questionário de onboarding
                new Cenario("usuario novo so questionario", new UserHistoryInput(3L,
                        List.of(), List.of(), List.of(), List.of(), List.of(),
                        List.of(exMachina.getId(), halloween.getId()),
                        Preferencias.de(List.of("Ficção científica"), List.of()))),
                // só registros sem nota nem curtida: entra o fallback de "assistiu"
                new Cenario("so assistiu sem nota", new UserHistoryInput(4L,
                        List.of(rev(duna, null, false, 5), rev(sicario, null, false, 8), rev(halloween, null, false, 12)),
                        List.of(), List.of(), List.of(aniquilacao.getId()), List.of(), List.of(), null)),
                // misto: review, favorito, questionário e watchlist ao mesmo tempo
                new Cenario("misto", new UserHistoryInput(5L,
                        List.of(rev(exMachina, 4.5, true, 3)), List.of(bladeRunner.getId()), List.of(),
                        List.of(sicario.getId()), List.of(), List.of(aniquilacao.getId()), null))
        );
    }

    private UserTasteProfile perfil(UserHistoryInput input) {
        InMemoryCandidateSource source = new InMemoryCandidateSource(acervo);
        Map<Long, MovieFeatures> feats = source.loadMovieFeatures(acervo.stream().map(Movie::getId).toList());
        return UserTasteProfile.build(input, feats, source.genreIdf(), hoje);
    }

    @Test
    void todaAncoraEhSementeEmHistoricosDiferentes() {
        for (Cenario c : cenarios()) {
            UserTasteProfile p = perfil(c.input());
            Set<Long> ancoras = p.positiveAnchors().stream().map(Anchor::movieId).collect(Collectors.toSet());
            assertFalse(ancoras.isEmpty(), c.nome() + ": o perfil deveria ter âncoras");
            assertTrue(sementes(c.input()).containsAll(ancoras),
                    c.nome() + ": âncora fora das sementes " + ancoras + " vs " + sementes(c.input()));
        }
    }

    @Test
    void watchlistEDispensadosNaoViramAncora() {
        for (Cenario c : cenarios()) {
            UserTasteProfile p = perfil(c.input());
            Set<Long> ancoras = p.positiveAnchors().stream().map(Anchor::movieId).collect(Collectors.toSet());
            Set<Long> soWatchlist = new HashSet<>(c.input().watchlistMovieIds());
            soWatchlist.removeAll(sementes(c.input()));
            for (Long id : soWatchlist) assertFalse(ancoras.contains(id), c.nome() + ": watchlist virou âncora: " + id);
            for (Long id : c.input().dismissedMovieIds()) assertFalse(ancoras.contains(id), c.nome() + ": dispensado virou âncora: " + id);
        }
    }

    @Test
    void sementeRecemAdicionadaViraAncora() {
        List<Cenario> cs = cenarios();
        UserHistoryInput antes = cs.get(1).input(); // só favoritos
        Movie novo = acervo.stream().filter(m -> m.getTitle().equals("Ex Machina")).findFirst().orElseThrow();
        assertFalse(sementes(antes).contains(novo.getId()));

        List<ReviewSignal> reviews = new ArrayList<>(antes.reviews());
        reviews.add(rev(novo, 5.0, true, 0));
        UserHistoryInput depois = new UserHistoryInput(antes.userId(), reviews, antes.favoriteFilmIds(), antes.favoritePeople(),
                antes.watchlistMovieIds(), antes.dismissedMovieIds(), antes.quizSeedMovieIds(), antes.quizPreferences());

        Set<Long> ancoras = perfil(depois).positiveAnchors().stream().map(Anchor::movieId).collect(Collectors.toSet());
        assertTrue(ancoras.contains(novo.getId()), "a review nova vira âncora");
        assertTrue(sementes(depois).contains(novo.getId()), "e passa a ser semente, então entra na seleção se estiver suja");
    }

    /**
     * Comparação antes e depois sobre o código real de leitura: PostgresCandidateSource.retrieve consulta
     * tb_movie_similarity só com as âncoras do perfil. Com o canal 1 completo (antes) ou só com sementes
     * (depois), o que essa consulta devolve é o mesmo, porque o filtro IN (:anchors) só pega sementes.
     */
    @Test
    void canal1EhLidoSoPelasAncorasDoPerfil() {
        for (Cenario c : cenarios()) {
            UserTasteProfile p = perfil(c.input());
            NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
            new PostgresCandidateSource(jdbc).retrieve(p, Set.of(), c.input().userId(), 450);

            ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
            ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
            verify(jdbc, atLeastOnce()).query(sql.capture(), params.capture(), any(RowCallbackHandler.class));

            List<Integer> leituras = new ArrayList<>();
            for (int i = 0; i < sql.getAllValues().size(); i++) {
                if (sql.getAllValues().get(i).contains("tb_movie_similarity")
                        && sql.getAllValues().get(i).contains("channel IN (1, 2)")) leituras.add(i);
            }
            assertEquals(1, leituras.size(), c.nome() + ": uma leitura do canal 1 por recomendação");
            @SuppressWarnings("unchecked")
            Collection<Long> lidos = (Collection<Long>) params.getAllValues().get(leituras.get(0)).getValue("anchors");
            Set<Long> ancoras = p.positiveAnchors().stream().map(Anchor::movieId).collect(Collectors.toSet());
            assertEquals(ancoras, new HashSet<>(lidos), c.nome() + ": o canal 1 é lido só pelas âncoras");
            assertTrue(sementes(c.input()).containsAll(lidos), c.nome() + ": e todas são sementes");

            // simulação das duas tabelas: completa (antes) e só sementes (depois); o filtro pelas âncoras dá o mesmo
            Map<Long, List<Long>> antes = new HashMap<>();
            for (Movie m : acervo) antes.put(m.getId(), List.of(m.getId() + 1000, m.getId() + 2000));
            Map<Long, List<Long>> depois = new HashMap<>(antes);
            depois.keySet().retainAll(sementes(c.input()));
            assertEquals(linhas(antes, lidos), linhas(depois, lidos), c.nome() + ": mesmas linhas antes e depois");
        }
    }

    private static Map<Long, List<Long>> linhas(Map<Long, List<Long>> tabela, Collection<Long> ancoras) {
        Map<Long, List<Long>> out = new HashMap<>();
        for (Long a : ancoras) if (tabela.containsKey(a)) out.put(a, tabela.get(a));
        return out;
    }

    @Test
    void selecaoDoJobCobreSoSementesComPrioridadeReviewFavoritoQuestionario() {
        String sql = SimilarityPrecomputeService.SEMENTES_SUJAS_SQL;
        assertTrue(sql.contains("m.sim_dirty = true"));
        int review = sql.indexOf("0 AS prioridade FROM tb_review");
        int favorito = sql.indexOf("SELECT movie_id, 1 FROM tb_favorite_film");
        int questionario = sql.indexOf("SELECT movie_id, 2 FROM tb_taste_seed");
        assertTrue(review > 0 && favorito > review && questionario > favorito, "review, depois favorito, depois questionário");
        assertTrue(sql.contains("ORDER BY s.prioridade"));
        assertFalse(sql.contains("tb_watchlist"), "watchlist não vira âncora, então não é semente");

        String contar = SimilarityPrecomputeService.CONTAR_SEMENTES_SUJAS_SQL;
        for (String tabela : List.of("tb_review", "tb_favorite_film", "tb_taste_seed")) assertTrue(contar.contains(tabela));
        assertFalse(contar.contains("tb_watchlist"));
    }

    @Test
    void cicloSemSementesSujasNaoCarregaNemGravaNada() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        PostgresCandidateSource source = mock(PostgresCandidateSource.class);
        when(jdbc.queryForList(eq(SimilarityPrecomputeService.SEMENTES_SUJAS_SQL), any(SqlParameterSource.class), eq(Long.class)))
                .thenReturn(List.of());
        SimilarityPrecomputeService job = new SimilarityPrecomputeService(jdbc, source, null, null, null, null, null);

        SimilarityPrecomputeService.PrecomputeResult r = job.precomputeContentSimilarity(1500);

        assertEquals(0, r.moviesProcessed());
        verify(jdbc).queryForList(eq(SimilarityPrecomputeService.SEMENTES_SUJAS_SQL), any(SqlParameterSource.class), eq(Long.class));
        verify(source, never()).loadMovieFeatures(any());
        verify(jdbc, never()).update(anyString(), any(SqlParameterSource.class));
    }

    @Test
    void sementesSujasSaoProcessadasEMarcadasLimpasComMetricas() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        JdbcTemplate plain = mock(JdbcTemplate.class);
        PostgresCandidateSource source = mock(PostgresCandidateSource.class);
        TransactionTemplate tx = mock(TransactionTemplate.class);
        List<Long> sementesSujas = List.of(7L, 9L);
        when(jdbc.queryForList(eq(SimilarityPrecomputeService.SEMENTES_SUJAS_SQL), any(SqlParameterSource.class), eq(Long.class)))
                .thenReturn(sementesSujas);
        when(jdbc.getJdbcTemplate()).thenReturn(plain);
        when(plain.queryForObject(SimilarityPrecomputeService.CONTAR_SEMENTES_SUJAS_SQL, Long.class)).thenReturn(0L);
        when(source.loadMovieFeatures(any())).thenReturn(Map.of());
        when(source.contagemDeFeatures()).thenReturn(new PostgresCandidateSource.ContagemDeFeatures(0, 0));
        doAnswer(inv -> {
            inv.<java.util.function.Consumer<org.springframework.transaction.TransactionStatus>>getArgument(0).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
        SimilarityPrecomputeService job = new SimilarityPrecomputeService(jdbc, source, null, null, null, tx, null);

        SimilarityPrecomputeService.PrecomputeResult r = job.precomputeContentSimilarity(1500);

        assertEquals(2, r.moviesProcessed());
        verify(source).loadMovieFeatures(sementesSujas);
        ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbc).update(eq("UPDATE tb_movie SET sim_dirty = false WHERE id IN (:ids)"), params.capture());
        assertEquals(sementesSujas, params.getValue().getValue("ids"), "só as sementes processadas ficam limpas");
        verify(source, times(2)).contagemDeFeatures();
        verify(plain).queryForObject(SimilarityPrecomputeService.CONTAR_SEMENTES_SUJAS_SQL, Long.class);

        // a contagem é só para o log: se falhar, o ciclo segue
        when(plain.queryForObject(SimilarityPrecomputeService.CONTAR_SEMENTES_SUJAS_SQL, Long.class))
                .thenThrow(new org.springframework.dao.QueryTimeoutException("timeout"));
        assertEquals(2, job.precomputeContentSimilarity(1500).moviesProcessed());
    }

    @Test
    void contagemDeFeaturesSeparaCacheDeBanco() {
        PostgresCandidateSource source = new PostgresCandidateSource(mock(NamedParameterJdbcTemplate.class));
        PostgresCandidateSource.ContagemDeFeatures antes = source.contagemDeFeatures();

        source.loadMovieFeatures(List.of(1L, 2L, 2L, 3L)); // sem banco de verdade: os 3 ids distintos vão ao banco

        assertEquals(new PostgresCandidateSource.ContagemDeFeatures(0, 3), source.contagemDeFeatures().desde(antes));
    }
}

package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.entities.DiscoveryPoolEntry;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DiscoveryCuratorTest {

    private static final LocalDate HOJE = LocalDate.of(2026, 12, 10);

    private static DiscoveryPoolEntry filme(long tmdbId, String titulo, LocalDate estreia,
                                            double nota, int votos, String idioma, String genero) {
        DiscoveryPoolEntry e = new DiscoveryPoolEntry();
        e.setTmdbId(tmdbId);
        e.setTitle(titulo);
        e.setReleaseDate(estreia);
        e.setReleaseYear(estreia != null ? estreia.getYear() : null);
        e.setPosterPath("/poster-" + tmdbId + ".jpg");
        e.setBackdropPath("/backdrop-" + tmdbId + ".jpg");
        e.setOverview("Sinopse de " + titulo);
        e.setOriginalLanguage(idioma);
        e.setGenres(genero);
        e.setTmdbRating(nota);
        e.setVoteCount(votos);
        e.setPopularity(80.0);
        e.setUpdatedAt(Instant.now());
        return e;
    }

    @Test
    void rejeitaNaoLancadosSemPosterOuMalAvaliados() {
        DiscoveryPoolEntry futuro = filme(1, "Ainda vai estrear", HOJE.plusDays(10), 8.5, 500, "en", "Drama");
        DiscoveryPoolEntry semPoster = filme(2, "Sem pôster", HOJE.minusDays(30), 8.2, 400, "en", "Drama");
        semPoster.setPosterPath(null);
        DiscoveryPoolEntry notaBaixa = filme(3, "Filme B", HOJE.minusDays(30), 5.4, 300, "en", "Terror");
        DiscoveryPoolEntry rotten = filme(4, "Hype ruim", HOJE.minusDays(20), 6.9, 600, "en", "Ação");
        rotten.setRtCritics(40);
        rotten.setRtAudience(55);
        DiscoveryPoolEntry estreiaBrBoa = filme(5, "Estreia fresca", HOJE.minusDays(15), 6.5, 40, "pt", "Drama");
        estreiaBrBoa.setInTheatersBr(true);

        assertFalse(DiscoveryCurator.elegivel(futuro, HOJE));
        assertFalse(DiscoveryCurator.elegivel(semPoster, HOJE));
        assertFalse(DiscoveryCurator.elegivel(notaBaixa, HOJE));
        assertFalse(DiscoveryCurator.elegivel(rotten, HOJE));
        assertTrue(DiscoveryCurator.elegivel(estreiaBrBoa, HOJE));
    }

    @Test
    void penalizaObviedadeEPriorizaDescobertaRecenteAclamada() {
        DiscoveryPoolEntry blockbusterSaturado = filme(10, "Clássico óbvio", HOJE.minusYears(6), 8.4, 28_000, "en", "Ação");
        blockbusterSaturado.setTrendingTmdb(true);

        DiscoveryPoolEntry descobertaAclamada = filme(11, "Aclamado recente", HOJE.minusDays(45), 7.9, 950, "ko", "Thriller");
        descobertaAclamada.setTrendingTmdb(true);
        descobertaAclamada.setTrendingTrakt(true);
        descobertaAclamada.setRtCritics(94);
        descobertaAclamada.setRtAudience(90);

        double scoreSaturado = DiscoveryCurator.calcularScore(blockbusterSaturado, HOJE, true);
        double scoreDescoberta = DiscoveryCurator.calcularScore(descobertaAclamada, HOJE, false);

        assertTrue(scoreDescoberta > scoreSaturado,
                "Descoberta recente aclamada deve pontuar acima de blockbuster saturado");
    }

    @Test
    void composicaoMistaGaranteVariedadeDeCategoriasGenerosEExclusoes() {
        List<DiscoveryPoolEntry> pool = new ArrayList<>();
        // 3 em alta (inglês)
        for (int i = 1; i <= 3; i++) {
            DiscoveryPoolEntry e = filme(100 + i, "Em Alta " + i, HOJE.minusDays(25 * i), 7.6, 800, "en",
                    i == 1 ? "Thriller" : i == 2 ? "Comédia" : "Ficção científica");
            e.setTrendingTmdb(true);
            e.setTrendingTrakt(true);
            e.setDiscoveryScore(DiscoveryCurator.calcularScore(e, HOJE, false));
            pool.add(e);
        }
        // 3 cinema mundial
        String[] idiomas = {"ko", "pt", "fr"};
        String[] gens = {"Drama", "Crime", "Mistério"};
        for (int i = 0; i < 3; i++) {
            DiscoveryPoolEntry e = filme(200 + i, "Mundial " + i, HOJE.minusMonths(6 + i), 7.9, 600, idiomas[i], gens[i]);
            e.setRtCritics(91);
            e.setDiscoveryScore(DiscoveryCurator.calcularScore(e, HOJE, false));
            pool.add(e);
        }
        // 2 joias escondidas
        DiscoveryPoolEntry joia1 = filme(301, "Joia 2019", HOJE.minusYears(7), 8.0, 1200, "ja", "Animação");
        joia1.setDiscoveryScore(DiscoveryCurator.calcularScore(joia1, HOJE, false));
        pool.add(joia1);

        DiscoveryPoolEntry joia2 = filme(302, "Joia 2020", HOJE.minusYears(6), 7.8, 900, "es", "Romance");
        joia2.setDiscoveryScore(DiscoveryCurator.calcularScore(joia2, HOJE, false));
        pool.add(joia2);

        // Exclui o 101 (já assistido pelo usuário)
        DiscoveryCurator.Selecao sel = DiscoveryCurator.selecionar(
                pool, DiscoveryCurator.TAB_ALL, Set.of(101L), Set.of(), Map.of(), HOJE, 42L, 0);

        assertNotNull(sel.destaque());
        assertEquals(6, sel.itens().size());

        List<DiscoveryPoolEntry> todos = new ArrayList<>();
        todos.add(sel.destaque());
        todos.addAll(sel.itens());

        assertTrue(todos.stream().noneMatch(e -> e.getTmdbId().equals(101L)), "Filme excluído não pode aparecer");
        assertTrue(todos.stream().anyMatch(DiscoveryCurator::ehInternacional), "Deve incluir cinema internacional");
        assertTrue(todos.stream().anyMatch(e -> DiscoveryCurator.ehJoia(e, HOJE)), "Deve incluir ao menos uma joia anterior");
    }

    @Test
    void renovarComSeedDiferenteRotacionaASelecao() {
        List<DiscoveryPoolEntry> pool = new ArrayList<>();
        String[] generos = {"Drama", "Thriller", "Comédia", "Ficção científica", "Crime", "Mistério", "Romance", "Animação"};
        for (int i = 1; i <= 18; i++) {
            DiscoveryPoolEntry e = filme(400 + i, "Filme " + i, HOJE.minusDays(20 + i * 10), 7.6, 700,
                    i % 3 == 0 ? "ko" : "en", generos[i % generos.length]);
            e.setTrendingTmdb(true);
            e.setDiscoveryScore(DiscoveryCurator.calcularScore(e, HOJE, false));
            pool.add(e);
        }

        DiscoveryCurator.Selecao leva0 = DiscoveryCurator.selecionar(pool, "trending", Set.of(), Set.of(), Map.of(), HOJE, 7L, 0);
        DiscoveryCurator.Selecao leva1 = DiscoveryCurator.selecionar(pool, "trending", Set.of(), Set.of(), Map.of(), HOJE, 7L, 1);

        assertNotNull(leva0.destaque());
        assertNotNull(leva1.destaque());
        List<Long> ids0 = new ArrayList<>();
        ids0.add(leva0.destaque().getTmdbId());
        leva0.itens().forEach(i -> ids0.add(i.getTmdbId()));

        List<Long> ids1 = new ArrayList<>();
        ids1.add(leva1.destaque().getTmdbId());
        leva1.itens().forEach(i -> ids1.add(i.getTmdbId()));

        assertNotEquals(ids0, ids1, "Seed diferente deve renovar a seleção");
    }
}

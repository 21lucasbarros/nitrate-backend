package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.config.SegundoPlano;
import com.lucasbarros.nitrate.dto.DiscoveryResponseDTO;
import com.lucasbarros.nitrate.entities.DiscoveryPoolEntry;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.repositories.DismissedRecommendationRepository;
import com.lucasbarros.nitrate.repositories.DiscoveryPoolRepository;
import com.lucasbarros.nitrate.repositories.MovieListRepository;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.WatchlistRepository;
import com.lucasbarros.nitrate.tmdb.TmdbClient;
import com.lucasbarros.nitrate.trakt.TraktClient;
import com.lucasbarros.nitrate.trakt.TraktProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DiscoveryServiceTest {

    @Mock private DiscoveryPoolRepository poolRepository;
    @Mock private MovieRepository movieRepository;
    @Mock private ReviewRepository reviewRepository;
    @Mock private WatchlistRepository watchlistRepository;
    @Mock private DismissedRecommendationRepository dismissedRepository;
    @Mock private MovieListRepository movieListRepository;
    @Mock private NitrateAccountService nitrateAccountService;
    @Mock private TmdbClient tmdbClient;
    @Mock private TraktClient traktClient;
    @Spy private TraktProperties traktProperties = new TraktProperties();
    @Mock private RottenTomatoesService rottenTomatoesService;
    @Mock private SegundoPlano segundoPlano;
    @InjectMocks private DiscoveryService service;

    private static DiscoveryPoolEntry candidato(long tmdbId, String titulo, String idioma, String genero) {
        DiscoveryPoolEntry e = new DiscoveryPoolEntry();
        e.setTmdbId(tmdbId);
        e.setTitle(titulo);
        e.setReleaseDate(LocalDate.now().minusDays(30));
        e.setReleaseYear(LocalDate.now().getYear());
        e.setPosterPath("/p" + tmdbId + ".jpg");
        e.setBackdropPath("/b" + tmdbId + ".jpg");
        e.setOverview("Sinopse " + titulo);
        e.setOriginalLanguage(idioma);
        e.setGenres(genero);
        e.setTmdbRating(7.8);
        e.setVoteCount(700);
        e.setPopularity(90.0);
        e.setTrendingTmdb(true);
        e.setCategory("trending");
        e.setReason("Em alta esta semana");
        e.setDiscoveryScore(0.85);
        e.setUpdatedAt(Instant.now());
        return e;
    }

    @Test
    void excluiFilmesAssistidosNaWatchlistDispensadosERecomendados() {
        List<DiscoveryPoolEntry> pool = List.of(
                candidato(10L, "Assistido", "en", "Drama"),
                candidato(20L, "Na Watchlist", "ko", "Thriller"),
                candidato(30L, "Dispensado", "fr", "Comédia"),
                candidato(40L, "Já Recomendado", "pt", "Crime"),
                candidato(50L, "Descoberta Real 1", "ja", "Mistério"),
                candidato(60L, "Descoberta Real 2", "en", "Ficção científica")
        );
        when(poolRepository.findAllByOrderByDiscoveryScoreDesc()).thenReturn(pool);

        Movie jaRecomendado = new Movie();
        jaRecomendado.setId(99L);
        jaRecomendado.setTmdbId(40L);
        when(movieRepository.findByTmdbIdIn(any())).thenReturn(List.of(jaRecomendado));
        when(movieRepository.findAllById(List.of(99L))).thenReturn(List.of(jaRecomendado));

        User user = new User();
        user.setId(1L);
        when(reviewRepository.findRegistrosParaDescoberta(user)).thenReturn(List.<Object[]>of(new Object[]{1L, 10L}));
        when(watchlistRepository.findIdsParaDescoberta(user)).thenReturn(List.<Object[]>of(new Object[]{2L, 20L}));
        when(dismissedRepository.findIdsParaDescoberta(user)).thenReturn(List.<Object[]>of(new Object[]{3L, 30L}));
        when(reviewRepository.findGenerosRejeitados(eq(user), anyDouble(), anyLong())).thenReturn(List.of());

        DiscoveryResponseDTO resposta = service.descobrir(user, "all", 0, List.of(99L));

        assertNotNull(resposta.featured());
        assertEquals(2, resposta.totalAvailable());
        List<Long> tmdbRetornados = new java.util.ArrayList<>();
        tmdbRetornados.add(resposta.featured().tmdbId());
        resposta.items().forEach(i -> tmdbRetornados.add(i.tmdbId()));

        assertTrue(tmdbRetornados.containsAll(List.of(50L, 60L)));
        assertFalse(tmdbRetornados.contains(10L));
        assertFalse(tmdbRetornados.contains(20L));
        assertFalse(tmdbRetornados.contains(30L));
        assertFalse(tmdbRetornados.contains(40L));
        verifyNoInteractions(tmdbClient);
    }
}

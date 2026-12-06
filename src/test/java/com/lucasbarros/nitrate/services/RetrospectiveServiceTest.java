package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.AnnualRetrospectiveDTO;
import com.lucasbarros.nitrate.entities.Actor;
import com.lucasbarros.nitrate.entities.Director;
import com.lucasbarros.nitrate.entities.Genre;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.MovieCast;
import com.lucasbarros.nitrate.entities.Review;
import com.lucasbarros.nitrate.entities.Series;
import com.lucasbarros.nitrate.entities.SeriesReview;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.SeriesReviewRepository;
import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

// retrospectiva anual: tudo calculado em memória a partir dos registros do ano (sem banco)
@ExtendWith(MockitoExtension.class)
class RetrospectiveServiceTest {

    @Mock private ReviewRepository reviewRepository;
    @Mock private SeriesReviewRepository seriesReviewRepository;
    @InjectMocks private RetrospectiveService service;

    private static final LocalDate INICIO = LocalDate.of(2026, 1, 1);
    private static final LocalDate FIM = LocalDate.of(2026, 12, 31);

    private final User user = new User("Ana Souza", "ana", "ana@x.com", "hash");
    private final List<Review> filmes = new ArrayList<>();
    private final List<SeriesReview> series = new ArrayList<>();
    private long proximoId = 1;

    private final Director villeneuve = new Director("Denis Villeneuve");
    private final Actor zendaya = new Actor("Zendaya");

    private Movie filme(String titulo, Director diretor, String genero, Actor... atores) {
        Movie m = new Movie(titulo, 2024, null, diretor, null);
        m.setId(proximoId++);
        if (genero != null) m.getGenres().add(new Genre(genero));
        for (Actor ator : atores) m.getCast().add(new MovieCast(m, ator, null));
        return m;
    }

    private Review registro(Movie filme, Double nota, boolean curtido, boolean reassistido, LocalDate dia) {
        Review r = new Review(user, filme);
        r.setId(proximoId++);
        r.setRating(nota);
        r.setLiked(curtido);
        r.setRewatch(reassistido);
        r.setWatchedOn(dia);
        filmes.add(r);
        return r;
    }

    private Series serie(String nome) {
        Series s = new Series();
        s.setId(proximoId++);
        s.setName(nome);
        return s;
    }

    private SeriesReview registroSerie(Series serie, Double nota, boolean curtido, LocalDate dia) {
        SeriesReview r = new SeriesReview(user, serie);
        r.setRating(nota);
        r.setLiked(curtido);
        r.setWatchedOn(dia);
        series.add(r);
        return r;
    }

    private void episodio(Series serie, int temporada, int episodio, LocalDate dia) {
        SeriesReview r = registroSerie(serie, null, false, dia);
        r.setSeasonNumber(temporada);
        r.setEpisodeNumber(episodio);
    }

    private AnnualRetrospectiveDTO calcular() {
        when(reviewRepository.findByUserAndWatchedOnBetweenOrderByWatchedOnAsc(user, INICIO, FIM)).thenReturn(filmes);
        when(seriesReviewRepository.findByUserAndWatchedOnBetweenOrderByWatchedOnAsc(user, INICIO, FIM)).thenReturn(series);
        return service.retrospectivaAnual(user, 2026);
    }

    @Test
    void contaFilmesPorMesEDiasComAlgumRegistro() {
        Movie duna = filme("Duna", villeneuve, "Ficção científica");
        Movie alien = filme("Alien", null, "Terror");
        registro(duna, 4.5, true, false, LocalDate.of(2026, 1, 10));
        registro(alien, 3.0, false, false, LocalDate.of(2026, 1, 10));
        registro(duna, 5.0, true, true, LocalDate.of(2026, 3, 2));
        registroSerie(serie("Severance"), 4.0, false, LocalDate.of(2026, 3, 2));
        registroSerie(serie("The Bear"), null, false, LocalDate.of(2026, 7, 20));

        AnnualRetrospectiveDTO retro = calcular();

        assertEquals(3, retro.filmsCount());
        assertEquals(1, retro.rewatchCount());
        assertEquals(2, retro.likesCount());
        assertEquals(3, retro.daysWatched()); // 10/01, 02/03 e 20/07: filme e série no mesmo dia contam uma vez
        assertEquals(4.2, retro.averageRating());
        assertEquals(12, retro.months().size());
        assertEquals("2026-01", retro.months().get(0).month());
        assertEquals(2, retro.months().get(0).films());
        assertEquals(1, retro.months().get(2).films());
        assertEquals(1, retro.months().get(2).series());
        assertEquals(1, retro.months().get(6).series());
        assertEquals(0, retro.months().get(11).films());
        assertEquals("Duna", retro.firstFilm().movie().getTitle());
        assertEquals(LocalDate.of(2026, 3, 2), retro.lastFilm().watchedOn());
    }

    @Test
    void filmeReassistidoApareceUmaVezNosFavoritosComAMelhorNota() {
        Movie duna = filme("Duna", villeneuve, null);
        Movie alien = filme("Alien", null, null);
        registro(duna, 3.5, false, false, LocalDate.of(2026, 2, 1));
        registro(alien, 4.0, false, false, LocalDate.of(2026, 2, 5));
        registro(duna, 5.0, true, true, LocalDate.of(2026, 9, 1));

        AnnualRetrospectiveDTO retro = calcular();

        assertEquals(2, retro.favorites().size());
        assertEquals("Duna", retro.favorites().get(0).movie().getTitle());
        assertEquals(5.0, retro.favorites().get(0).rating());
        assertEquals("Alien", retro.favorites().get(1).movie().getTitle());
    }

    @Test
    void atorRecorrenteNoAnoPrecisaDeTresFilmes() {
        Actor timothee = new Actor("Timothée Chalamet");
        registro(filme("Duna", villeneuve, null, zendaya, timothee), null, false, false, LocalDate.of(2026, 1, 1));
        registro(filme("Duna 2", villeneuve, null, zendaya, timothee), null, false, false, LocalDate.of(2026, 1, 2));
        registro(filme("Rivais", null, null, zendaya), null, false, false, LocalDate.of(2026, 1, 3));

        AnnualRetrospectiveDTO retro = calcular();

        assertEquals(1, retro.topActors().size());
        assertEquals("Zendaya", retro.topActors().get(0).name());
        assertEquals("Denis Villeneuve", retro.topDirectors().get(0).name());
        assertEquals(2, retro.topDirectors().get(0).count());
    }

    @Test
    void serieDoAnoPelaMaiorNotaDepoisPorQuantosRegistros() {
        Series severance = serie("Severance");
        Series bear = serie("The Bear");
        Series lost = serie("Lost");
        registroSerie(severance, 3.5, false, LocalDate.of(2026, 1, 1));
        registroSerie(severance, 4.5, false, LocalDate.of(2026, 2, 1));
        registroSerie(lost, 4.5, false, LocalDate.of(2026, 3, 1));
        registroSerie(bear, null, true, LocalDate.of(2026, 4, 1));

        AnnualRetrospectiveDTO retro = calcular();

        assertEquals(3, retro.seriesCount());
        assertEquals(4, retro.seriesEntriesCount());
        // Severance e Lost empatam na nota 4,5: Severance teve mais registros
        assertEquals("Severance", retro.topSeries().get(0).series().name());
        assertEquals(4.5, retro.topSeries().get(0).rating());
        assertEquals(2, retro.topSeries().get(0).entries());
        assertEquals("Lost", retro.topSeries().get(1).series().name());
        assertTrue(retro.topSeries().get(2).liked());
    }

    @Test
    void numerosDasSeriesSeparamEpisodioTemporadaESerieInteira() {
        Series bear = serie("The Bear");
        Series lost = serie("Lost");
        for (int e = 1; e <= 4; e++) episodio(bear, 1, e, LocalDate.of(2026, 3, 14));
        SeriesReview temporada = registroSerie(bear, 4.0, true, LocalDate.of(2026, 3, 20));
        temporada.setSeasonNumber(2);
        temporada.setText("Melhor temporada");
        registroSerie(lost, 5.0, false, LocalDate.of(2026, 5, 1)).setRewatch(true);

        AnnualRetrospectiveDTO.SeriesStats stats = calcular().seriesStats();

        assertEquals(4, stats.episodes());
        assertEquals(1, stats.seasons());
        assertEquals(1, stats.completeSeries());
        assertEquals(1, stats.reviewsCount());
        assertEquals(1, stats.likesCount());
        assertEquals(1, stats.rewatchCount());
        assertEquals(4.5, stats.averageRating());
        assertEquals("The Bear", stats.mostWatched().series().name());
        assertEquals(5, stats.mostWatched().entries());
        assertEquals(LocalDate.of(2026, 3, 14), stats.bingeDay().date());
        assertEquals(4, stats.bingeDay().entries());
        assertEquals("The Bear", stats.bingeDay().series().name());
    }

    @Test
    void generosECriadoresContamSeriesENaoRegistros() {
        Series bear = serie("The Bear");
        bear.setGenres(List.of("Comédia", "Drama"));
        bear.setCreators("Christopher Storer");
        Series breaking = serie("Breaking Bad");
        breaking.setGenres(List.of("Drama"));
        breaking.setCreators("Vince Gilligan");
        Series saul = serie("Better Call Saul");
        saul.setGenres(List.of("Drama", "Crime"));
        saul.setCreators("Vince Gilligan, Peter Gould");
        for (int e = 1; e <= 10; e++) episodio(bear, 1, e, LocalDate.of(2026, 1, e));
        registroSerie(breaking, null, false, LocalDate.of(2026, 2, 1));
        registroSerie(saul, null, false, LocalDate.of(2026, 2, 2));

        AnnualRetrospectiveDTO.SeriesStats stats = calcular().seriesStats();

        // Drama em 3 séries vence Comédia, mesmo com The Bear tendo 10 registros
        assertEquals("Drama", stats.topGenres().get(0).name());
        assertEquals(3, stats.topGenres().get(0).count());
        // só quem criou duas séries do ano entra
        assertEquals(1, stats.topCreators().size());
        assertEquals("Vince Gilligan", stats.topCreators().get(0).name());
        // nenhum dia teve 3 registros
        assertNull(stats.bingeDay());
    }

    @Test
    void anoSemRegistrosVoltaZerado() {
        AnnualRetrospectiveDTO retro = calcular();

        assertEquals(0, retro.filmsCount());
        assertNull(retro.averageRating());
        assertNull(retro.firstFilm());
        assertTrue(retro.topSeries().isEmpty());
        assertEquals(12, retro.months().size());
        assertNull(retro.seriesStats().mostWatched());
        assertNull(retro.seriesStats().bingeDay());
    }

    @Test
    void recusaAnoForaDoIntervalo() {
        assertThrows(ValidacaoException.class, () -> service.retrospectivaAnual(user, 1800));
        assertThrows(ValidacaoException.class, () -> service.retrospectivaAnual(user, 3000));
    }
}

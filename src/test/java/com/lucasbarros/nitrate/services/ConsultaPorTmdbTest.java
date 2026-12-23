package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.Series;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.SeriesRepository;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import com.lucasbarros.nitrate.tmdb.TmdbClient;
import com.lucasbarros.nitrate.tmdb.TmdbImportService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// a consulta da renderização no servidor: só o banco, nunca o TMDB nem gravações (sem banco)
@ExtendWith(MockitoExtension.class)
class ConsultaPorTmdbTest {

    @Mock private MovieRepository movieRepository;
    @Mock private SeriesRepository seriesRepository;
    @Mock private TmdbClient tmdbClient;
    @Mock private TmdbImportService tmdbImportService;
    @InjectMocks private MovieService movieService;
    @InjectMocks private SeriesService seriesService;

    @Test
    void filmeNoCatalogoVemDoBanco() {
        Movie filme = new Movie();
        filme.setId(7L);
        filme.setTmdbId(603L);
        filme.setTitle("Matrix");
        filme.setSlug("matrix-1999");
        when(movieRepository.findByTmdbId(603L)).thenReturn(Optional.of(filme));

        assertEquals("matrix-1999", movieService.consultarPorTmdbId(603L).getSlug());
        verifyNoInteractions(tmdbClient, tmdbImportService);
        verify(movieRepository, never()).save(any());
    }

    @Test
    void filmeForaDoCatalogoE404SemImportar() {
        when(movieRepository.findByTmdbId(999L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> movieService.consultarPorTmdbId(999L));
        verifyNoInteractions(tmdbClient, tmdbImportService);
        verify(movieRepository, never()).save(any());
    }

    @Test
    void serieNoCatalogoVemDoBanco() {
        Series serie = new Series();
        serie.setId(3L);
        serie.setTmdbId(1396L);
        serie.setName("Breaking Bad");
        serie.setSlug("breaking-bad-2008");
        when(seriesRepository.findByTmdbId(1396L)).thenReturn(Optional.of(serie));

        assertEquals("breaking-bad-2008", seriesService.consultarPorTmdbId(1396L).slug());
        verifyNoInteractions(tmdbClient);
        verify(seriesRepository, never()).save(any());
    }

    @Test
    void serieForaDoCatalogoE404SemImportar() {
        when(seriesRepository.findByTmdbId(999L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> seriesService.consultarPorTmdbId(999L));
        verifyNoInteractions(tmdbClient);
        verify(seriesRepository, never()).save(any());
    }
}

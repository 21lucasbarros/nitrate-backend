package com.lucasbarros.nitrate.graph;

import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.MovieCast;
import com.lucasbarros.nitrate.entities.RoleType;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.when;

// montagem do grafo a partir das consultas em stream (sem banco): o que cada linha vira e o fechamento das consultas
@ExtendWith(MockitoExtension.class)
class MovieGraphCacheTest {

    @Mock private MovieRepository movieRepository;
    @Mock private ReviewRepository reviewRepository;
    @InjectMocks private MovieGraphCache cache;

    private static Object[] resumo(long id, String titulo, Long diretorId, String diretor) {
        return new Object[]{id, titulo, 2000, 4.0, id * 10, "slug-" + id, "/p" + id + ".jpg",
                LocalDate.of(2000, 1, 1), diretorId, diretor, null, null};
    }

    @Test
    void montaFilmesGenerosEElencoEFechaAsConsultas() {
        AtomicInteger fechadas = new AtomicInteger();
        when(movieRepository.streamResumosParaGrafo()).thenReturn(Stream.of(
                resumo(1, "Heat", 7L, "Michael Mann"),
                resumo(2, "Collateral", 7L, "Michael Mann")).onClose(fechadas::incrementAndGet));
        when(movieRepository.streamGenerosParaGrafo()).thenReturn(Stream.of(
                new Object[]{1L, 80L, "Crime"},
                new Object[]{2L, 80L, "Crime"},
                new Object[]{99L, 80L, "Crime"}).onClose(fechadas::incrementAndGet)); // 99: importado entre as consultas
        when(movieRepository.streamElencoParaGrafo()).thenReturn(Stream.of(
                new Object[]{1L, 500L, "Al Pacino", RoleType.PROTAGONIST},
                new Object[]{1L, 501L, "Robert De Niro", RoleType.PROTAGONIST},
                new Object[]{2L, 501L, "Robert De Niro", RoleType.CAMEO}).onClose(fechadas::incrementAndGet));
        when(reviewRepository.findCurtidasParaGrafo(anyDouble())).thenReturn(List.of());

        MovieGraph grafo = cache.obter();

        assertEquals(3, fechadas.get());
        assertEquals(2, grafo.getAllMovies().size());
        Movie heat = grafo.getMovie(1L);
        Movie collateral = grafo.getMovie(2L);
        assertEquals("Heat", heat.getTitle());
        assertEquals(10L, heat.getTmdbId());
        // diretor, gênero e ator repetidos viram a mesma instância
        assertSame(heat.getDirector(), collateral.getDirector());
        assertSame(heat.getGenres().iterator().next(), collateral.getGenres().iterator().next());
        assertEquals(2, heat.getCast().size());
        MovieCast deNiroEmCollateral = collateral.getCast().getFirst();
        assertSame(heat.getCast().get(1).getActor(), deNiroEmCollateral.getActor());
        assertSame(collateral, deNiroEmCollateral.getMovie());
        assertEquals(RoleType.CAMEO, deNiroEmCollateral.getRole());
    }
}

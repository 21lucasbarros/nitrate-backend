package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.MoviePosterDTO;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.Review;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserMoviePoster;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.UserMoviePosterRepository;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// o pôster escolhido para um filme no perfil: tabela própria, copiada para os registros (sem banco)
@ExtendWith(MockitoExtension.class)
class MoviePosterServiceTest {

    @Mock private UserMoviePosterRepository userMoviePosterRepository;
    @Mock private ReviewRepository reviewRepository;
    @Mock private MovieRepository movieRepository;
    @Mock private PosterService posterService;
    @InjectMocks private MoviePosterService moviePosterService;

    private User ana;
    private Movie filme;

    @BeforeEach
    void configura() {
        ana = new User("ana", "ana", "ana@x.com", "hash");
        ana.setId(1L);
        filme = new Movie();
        filme.setId(10L);
        filme.setPosterPath("/padrao.jpg");
        lenient().when(movieRepository.findById(10L)).thenReturn(Optional.of(filme));
    }

    @Test
    void trocarSemRegistroGuardaNaTabela() {
        when(posterService.conferirFilme(filme, "/outro.jpg")).thenReturn("/outro.jpg");
        when(userMoviePosterRepository.findByUserAndMovie(ana, filme)).thenReturn(Optional.empty());
        when(reviewRepository.findByUserAndMovieOrderByCreatedAtDesc(ana, filme)).thenReturn(List.of());

        MoviePosterDTO dto = moviePosterService.definir(ana, 10L, "/outro.jpg");

        ArgumentCaptor<UserMoviePoster> salvo = ArgumentCaptor.forClass(UserMoviePoster.class);
        verify(userMoviePosterRepository).save(salvo.capture());
        assertEquals("/outro.jpg", salvo.getValue().getPosterPath());
        assertEquals("/outro.jpg", dto.posterPath());
        assertTrue(dto.custom());
    }

    @Test
    void trocarCopiaParaTodosOsRegistrosDoFilme() {
        Review primeiro = new Review(ana, filme);
        Review reassistido = new Review(ana, filme);
        when(posterService.conferirFilme(filme, "/outro.jpg")).thenReturn("/outro.jpg");
        when(userMoviePosterRepository.findByUserAndMovie(ana, filme)).thenReturn(Optional.empty());
        when(reviewRepository.findByUserAndMovieOrderByCreatedAtDesc(ana, filme)).thenReturn(List.of(reassistido, primeiro));

        moviePosterService.definir(ana, 10L, "/outro.jpg");

        assertEquals("/outro.jpg", primeiro.getPosterPath());
        assertEquals("/outro.jpg", reassistido.getPosterPath());
    }

    @Test
    void voltarAoPadraoApagaAEscolhaELimpaOsRegistros() {
        UserMoviePoster atual = new UserMoviePoster(ana, filme, "/outro.jpg");
        Review registro = new Review(ana, filme);
        registro.setPosterPath("/outro.jpg");
        when(posterService.conferirFilme(filme, "")).thenReturn(null);
        when(userMoviePosterRepository.findByUserAndMovie(ana, filme)).thenReturn(Optional.of(atual));
        when(reviewRepository.findByUserAndMovieOrderByCreatedAtDesc(ana, filme)).thenReturn(List.of(registro));

        MoviePosterDTO dto = moviePosterService.definir(ana, 10L, "");

        verify(userMoviePosterRepository).delete(atual);
        assertNull(registro.getPosterPath());
        assertEquals("/padrao.jpg", dto.posterPath());
        assertFalse(dto.custom());
    }

    @Test
    void trocarDeNovoAtualizaALinhaQueJaExiste() {
        UserMoviePoster atual = new UserMoviePoster(ana, filme, "/outro.jpg");
        when(userMoviePosterRepository.findByUserAndMovie(ana, filme)).thenReturn(Optional.of(atual));

        moviePosterService.guardar(ana, filme, "/terceiro.jpg");

        assertEquals("/terceiro.jpg", atual.getPosterPath());
        verify(userMoviePosterRepository, never()).save(any());
    }

    @Test
    void filmeQueNaoExisteDa404() {
        when(movieRepository.findById(99L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> moviePosterService.definir(ana, 99L, "/outro.jpg"));
    }

    @Test
    void doUsuarioMapeiaPorFilme() {
        when(userMoviePosterRepository.findByUser(ana)).thenReturn(List.of(new UserMoviePoster(ana, filme, "/outro.jpg")));
        assertEquals(Map.of(10L, "/outro.jpg"), moviePosterService.doUsuario(ana));
    }
}

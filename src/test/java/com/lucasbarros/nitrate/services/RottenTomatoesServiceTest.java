package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.RottenTomatoesDTO;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.trakt.TraktClient;
import com.lucasbarros.nitrate.trakt.TraktProperties;
import com.lucasbarros.nitrate.trakt.dto.TraktRatingsDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.ResourceAccessException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// as notas do Rotten Tomatoes pela Trakt (sem rede): cache, título sem nota, falha e chave ausente
@ExtendWith(MockitoExtension.class)
class RottenTomatoesServiceTest {

    @Mock private TraktClient traktClient;
    @Mock private MovieRepository movieRepository;
    @Mock private SeriesService seriesService;
    @Spy private TraktProperties properties = new TraktProperties();
    @InjectMocks private RottenTomatoesService service;

    @BeforeEach
    void configura() {
        properties.setClientId("chave");
        Movie matrix = new Movie();
        matrix.setId(1L);
        matrix.setTmdbId(603L);
        lenient().when(movieRepository.findById(1L)).thenReturn(Optional.of(matrix));
    }

    private static TraktRatingsDTO notas(Integer criticos, String estado, Integer publico, String estadoPublico) {
        TraktRatingsDTO.RottenTomatoes rt = new TraktRatingsDTO.RottenTomatoes();
        rt.setRating(criticos);
        rt.setState(estado);
        rt.setUserRating(publico);
        rt.setUserState(estadoPublico);
        rt.setLink("https://www.rottentomatoes.com/m/matrix");
        TraktRatingsDTO resposta = new TraktRatingsDTO();
        resposta.setRottenTomatoes(rt);
        return resposta;
    }

    @Test
    void trazAsDuasNotasEGuardaEmCache() {
        when(traktClient.buscarTraktId(TraktClient.Tipo.FILME, 603L)).thenReturn(481L);
        when(traktClient.buscarNotas(TraktClient.Tipo.FILME, 481L)).thenReturn(notas(83, "fresh", 85, "upright"));

        RottenTomatoesDTO rt = service.doFilme(1L);
        service.doFilme(1L);

        assertEquals(new RottenTomatoesDTO(83, "fresh", 85, "upright", "https://www.rottentomatoes.com/m/matrix"), rt);
        verify(traktClient, times(1)).buscarNotas(TraktClient.Tipo.FILME, 481L);
    }

    @Test
    void semNotaDosCriticosNaoMandaOEstado() {
        when(traktClient.buscarTraktId(TraktClient.Tipo.FILME, 603L)).thenReturn(481L);
        when(traktClient.buscarNotas(TraktClient.Tipo.FILME, 481L)).thenReturn(notas(null, "rotten", 70, "upright"));

        RottenTomatoesDTO rt = service.doFilme(1L);

        assertNull(rt.critics());
        assertNull(rt.criticsState());
        assertEquals(70, rt.audience());
    }

    @Test
    void tituloQueATraktNaoConheceVemVazio() {
        when(traktClient.buscarTraktId(TraktClient.Tipo.FILME, 603L)).thenReturn(null);

        assertEquals(RottenTomatoesDTO.vazio(), service.doFilme(1L));
        verify(traktClient, never()).buscarNotas(any(), any());
    }

    @Test
    void falhaDaTraktNaoDerrubaAPaginaENaoRepeteAChamada() {
        when(traktClient.buscarTraktId(TraktClient.Tipo.FILME, 603L)).thenThrow(new ResourceAccessException("timeout"));

        assertEquals(RottenTomatoesDTO.vazio(), service.doFilme(1L));
        assertEquals(RottenTomatoesDTO.vazio(), service.doFilme(1L));
        verify(traktClient, times(1)).buscarTraktId(TraktClient.Tipo.FILME, 603L);
    }

    @Test
    void semAChaveNemChamaATrakt() {
        properties.setClientId("");

        assertEquals(RottenTomatoesDTO.vazio(), service.doFilme(1L));
        verify(traktClient, never()).buscarTraktId(any(), any());
    }
}

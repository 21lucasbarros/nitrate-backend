package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.tmdb.TmdbClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// quem o TMDB não tem fica marcado e não vai ao TMDB de novo; uma falha passageira não marca (sem banco)
@ExtendWith(MockitoExtension.class)
class TitulosAlternativosTest {

    @Mock private TmdbClient tmdbClient;
    @Mock private NamedParameterJdbcTemplate jdbc;
    @InjectMocks private TitulosAlternativos titulosAlternativos;

    private static HttpClientErrorException naoEncontrado() {
        return HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", HttpHeaders.EMPTY, new byte[0], null);
    }

    @Test
    void filmeQueNaoExisteNoTmdbFicaMarcadoEConhecidoSemTitulos() {
        when(tmdbClient.buscarTitulosDoFilme(1779608L)).thenThrow(naoEncontrado());

        Map<Long, List<String>> titulos = titulosAlternativos.buscar(TitulosAlternativos.Tipo.FILME, List.of(1779608L));

        assertEquals(List.of(), titulos.get(1779608L));
        verify(jdbc).update(contains("tb_titulo_alternativo_ausente"), any(MapSqlParameterSource.class));

        // a segunda busca vem da memória: não vai ao TMDB de novo
        titulosAlternativos.buscar(TitulosAlternativos.Tipo.FILME, List.of(1779608L));
        verify(tmdbClient, times(1)).buscarTitulosDoFilme(1779608L);
    }

    @Test
    void falhaPassageiraNaoMarcaEPodeSerPedidaDeNovo() {
        when(tmdbClient.buscarTitulosDoFilme(603L)).thenThrow(new ResourceAccessException("timeout"));

        Map<Long, List<String>> titulos = titulosAlternativos.buscar(TitulosAlternativos.Tipo.FILME, List.of(603L));

        assertFalse(titulos.containsKey(603L));
        verify(jdbc, never()).update(contains("tb_titulo_alternativo_ausente"), any(MapSqlParameterSource.class));
    }
}

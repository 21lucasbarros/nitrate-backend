package com.lucasbarros.nitrate.trakt;

import com.lucasbarros.nitrate.trakt.dto.TraktMovieListItemDTO;
import com.lucasbarros.nitrate.trakt.dto.TraktRatingsDTO;
import com.lucasbarros.nitrate.trakt.dto.TraktSearchResultDTO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Arrays;
import java.util.List;

/**
 * API da Trakt (developer.trakt.tv), só leitura de dados públicos: não precisa de OAuth, só do
 * client-id no header trakt-api-key. Limite da chave: 1.000 GETs a cada 5 minutos.
 */
@Component
public class TraktClient {

    /** filme ou série, nos caminhos da Trakt (/movies, /shows) e no type da busca (movie, show) */
    public enum Tipo {
        FILME("movie", "movies"),
        SERIE("show", "shows");

        private final String busca;
        private final String caminho;

        Tipo(String busca, String caminho) {
            this.busca = busca;
            this.caminho = caminho;
        }
    }

    @Autowired
    private TraktProperties properties;

    private RestClient restClient() {
        return RestClient.builder()
                .baseUrl(properties.getBaseURL())
                .defaultHeader("trakt-api-version", "2")
                .defaultHeader("trakt-api-key", properties.getClientId())
                .defaultHeader("User-Agent", "Nitrate/1.0")
                .build();
    }

    /** o id da Trakt de um filme ou série do TMDB; nulo se a Trakt não conhece o título */
    public Long buscarTraktId(Tipo tipo, Long tmdbId) {
        TraktSearchResultDTO[] resultados = restClient().get()
                .uri(uriBuilder -> uriBuilder
                        .path("/search/tmdb/{id}")
                        .queryParam("type", tipo.busca)
                        .build(tmdbId))
                .retrieve()
                .body(TraktSearchResultDTO[].class);
        if (resultados == null) return null;
        // a busca por id do TMDB pode trazer outro título com o mesmo número: confere o id
        return Arrays.stream(resultados)
                .map(TraktSearchResultDTO::item)
                .filter(item -> item != null && item.getIds() != null && tmdbId.equals(item.getIds().getTmdb()))
                .map(item -> item.getIds().getTrakt())
                .findFirst()
                .orElse(null);
    }

    /** as notas de outras bases (Rotten Tomatoes, IMDb...) que a Trakt guarda para o título */
    public TraktRatingsDTO buscarNotas(Tipo tipo, Long traktId) {
        return restClient().get()
                .uri(uriBuilder -> uriBuilder
                        .path("/" + tipo.caminho + "/{id}/ratings")
                        .queryParam("extended", "all")
                        .build(traktId))
                .retrieve()
                .body(TraktRatingsDTO.class);
    }

    /** filmes sendo assistidos agora por mais pessoas na Trakt (termômetro de hype em tempo real) */
    public List<TraktMovieListItemDTO> buscarFilmesEmAlta(int limite) {
        TraktMovieListItemDTO[] resposta = restClient().get()
                .uri(uriBuilder -> uriBuilder
                        .path("/movies/trending")
                        .queryParam("limit", limite)
                        .build())
                .retrieve()
                .body(TraktMovieListItemDTO[].class);
        return resposta == null ? List.of() : Arrays.asList(resposta);
    }

    /** filmes mais assistidos na última semana na Trakt */
    public List<TraktMovieListItemDTO> buscarFilmesMaisAssistidosSemana(int limite) {
        TraktMovieListItemDTO[] resposta = restClient().get()
                .uri(uriBuilder -> uriBuilder
                        .path("/movies/watched/weekly")
                        .queryParam("limit", limite)
                        .build())
                .retrieve()
                .body(TraktMovieListItemDTO[].class);
        return resposta == null ? List.of() : Arrays.asList(resposta);
    }
}

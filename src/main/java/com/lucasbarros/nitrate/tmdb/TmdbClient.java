package com.lucasbarros.nitrate.tmdb;

import com.lucasbarros.nitrate.tmdb.dto.TmdbCollectionDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieImagesDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonSearchResponseDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPopularResponseDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbReleaseDatesDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbTitulosDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbTvDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbTvListResponseDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbTvSeasonDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbWatchProvidersDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;

@Component
public class TmdbClient {

    private static final Logger log = LoggerFactory.getLogger(TmdbClient.class);

    @Autowired
    private TmdbProperties properties;

    @Autowired
    private TmdbOrcamento orcamento;

    // toda chamada passa por aqui: cada uma gasta uma ficha do orçamento por minuto (TmdbOrcamento)
    private RestClient restClient() {
        orcamento.consumir();
        return RestClient.builder().baseUrl(properties.getBaseURL()).build();
    }

    /**
     * Pede em pt-BR e, se algum nome ou título ficou sem tradução (o TMDB devolve o original, como
     * "전도연"), pede de novo em en-US e completa com o inglês (NomesEmPortugues). Se a segunda
     * chamada falhar, fica o que veio em pt-BR.
     */
    private <T> T emPortugues(Function<String, T> buscar, Predicate<T> faltaTraducao, BiConsumer<T, T> completar) {
        T emPortugues = buscar.apply("pt-BR");
        if (emPortugues == null || !faltaTraducao.test(emPortugues)) return emPortugues;
        try {
            T emIngles = buscar.apply("en-US");
            if (emIngles != null) completar.accept(emPortugues, emIngles);
        } catch (RuntimeException e) {
            log.warn("TMDB: falha ao buscar os nomes em inglês: {}", e.getMessage());
        }
        return emPortugues;
    }

    public TmdbPopularResponseDTO buscarFilmesPopulares(int pagina) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/movie/popular")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .queryParam("page", pagina)
                            .build())
                    .retrieve()
                    .body(TmdbPopularResponseDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    /**
     * Filmes em alta da semana no TMDB (buscas, visitas e engajamento global).
     */
    public TmdbPopularResponseDTO filmesEmAltaSemana(int pagina) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/trending/movie/week")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .queryParam("page", pagina)
                            .build())
                    .retrieve()
                    .body(TmdbPopularResponseDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    /**
     * Filmes em cartaz nos cinemas do Brasil agora.
     */
    public TmdbPopularResponseDTO filmesEmCartazBrasil(int pagina) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/movie/now_playing")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .queryParam("region", "BR")
                            .queryParam("page", pagina)
                            .build())
                    .retrieve()
                    .body(TmdbPopularResponseDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    /** filtros para /discover/movie na curadoria de descoberta */
    public record DiscoverParams(
            String sortBy,
            String releaseDateGte,
            String releaseDateLte,
            Double voteAverageGte,
            Integer voteCountGte,
            Integer voteCountLte,
            String withoutOriginalLanguage,
            String withoutGenres,
            int page
    ) {}

    public TmdbPopularResponseDTO descobrirFilmes(DiscoverParams filtros) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> {
                        uriBuilder
                                .path("/discover/movie")
                                .queryParam("api_key", properties.getApiKey())
                                .queryParam("language", lingua)
                                .queryParam("include_adult", false)
                                .queryParam("include_video", false)
                                .queryParam("page", Math.max(1, filtros.page()));
                        if (filtros.sortBy() != null) uriBuilder.queryParam("sort_by", filtros.sortBy());
                        if (filtros.releaseDateGte() != null) uriBuilder.queryParam("primary_release_date.gte", filtros.releaseDateGte());
                        if (filtros.releaseDateLte() != null) uriBuilder.queryParam("primary_release_date.lte", filtros.releaseDateLte());
                        if (filtros.voteAverageGte() != null) uriBuilder.queryParam("vote_average.gte", filtros.voteAverageGte());
                        if (filtros.voteCountGte() != null) uriBuilder.queryParam("vote_count.gte", filtros.voteCountGte());
                        if (filtros.voteCountLte() != null) uriBuilder.queryParam("vote_count.lte", filtros.voteCountLte());
                        if (filtros.withoutOriginalLanguage() != null) uriBuilder.queryParam("without_original_language", filtros.withoutOriginalLanguage());
                        if (filtros.withoutGenres() != null) uriBuilder.queryParam("without_genres", filtros.withoutGenres());
                        return uriBuilder.build();
                    })
                    .retrieve()
                    .body(TmdbPopularResponseDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    /**
     * Filmes com uma palavra-chave do TMDB, dos mais populares para os menos (ex.: 4344 = "musical",
     * que o TMDB usa no lugar de um gênero). Só com algum número de votos, para ficar nos conhecidos.
     */
    public TmdbPopularResponseDTO descobrirPorPalavraChave(int palavraChave, int pagina) {
        return restClient().get()
                .uri(uriBuilder -> uriBuilder
                        .path("/discover/movie")
                        .queryParam("api_key", properties.getApiKey())
                        .queryParam("with_keywords", palavraChave)
                        .queryParam("sort_by", "popularity.desc")
                        .queryParam("include_adult", false)
                        .queryParam("vote_count.gte", 20)
                        .queryParam("page", pagina)
                        .build())
                .retrieve()
                .body(TmdbPopularResponseDTO.class);
    }

    /** só os detalhes do filme (sem elenco): para preencher dados que faltam, como a data de estreia */
    public TmdbMovieDetailDTO buscarDetalhes(Long tmdbId) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/movie/{id}")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .build(tmdbId))
                    .retrieve()
                    .body(TmdbMovieDetailDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    public TmdbMovieDetailDTO buscarDetalhesComCreditos(Long tmdbId) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/movie/{id}")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .queryParam("append_to_response", "credits,keywords")
                            .build(tmdbId))
                    .retrieve()
                    .body(TmdbMovieDetailDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    /**
     * detalhes com as cenas do filme (backdrops) para escolher o fundo do perfil. O idioma das
     * imagens fica sem filtro de pt-BR: as cenas sem texto (null) são a maioria e as melhores.
     */
    public TmdbMovieDetailDTO buscarDetalhesComImagens(Long tmdbId) {
        return restClient().get()
                .uri(uriBuilder -> uriBuilder
                        .path("/movie/{id}")
                        .queryParam("api_key", properties.getApiKey())
                        .queryParam("language", "pt-BR")
                        .queryParam("append_to_response", "images")
                        .queryParam("include_image_language", "null,pt,en")
                        .build(tmdbId))
                .retrieve()
                .body(TmdbMovieDetailDTO.class);
    }

    public TmdbPopularResponseDTO pesquisarFilmes(String termo) {
        return pesquisarFilmes(termo, null);
    }

    /**
     * com `ano`, só traz filmes com alguma estreia naquele ano (essencial para títulos repetidos).
     * `year` considera qualquer data de lançamento (festival, outro país); `primary_release_year`
     * só a principal, e deixaria de fora filmes como Obsession (2025 no festival, 2026 no circuito).
     */
    public TmdbPopularResponseDTO pesquisarFilmes(String termo, Integer ano) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> {
                        uriBuilder
                                .path("/search/movie")
                                .queryParam("api_key", properties.getApiKey())
                                .queryParam("language", lingua)
                                .queryParam("include_adult", false)
                                .queryParam("query", termo);
                        if (ano != null) uriBuilder.queryParam("year", ano);
                        return uriBuilder.build();
                    })
                    .retrieve()
                    .body(TmdbPopularResponseDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    public TmdbPersonSearchResponseDTO pesquisarPessoas(String termo) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/search/person")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .queryParam("include_adult", false)
                            .queryParam("query", termo)
                            .build())
                    .retrieve()
                    .body(TmdbPersonSearchResponseDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    /** só nome e foto, sem a filmografia (para guardar favoritos) */
    public TmdbPersonDetailDTO buscarPessoa(Long personId) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/person/{id}")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .build(personId))
                    .retrieve()
                    .body(TmdbPersonDetailDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    /** nome em inglês, para o slug de quem o TMDB devolve no alfabeto original (ex.: diretores gregos) */
    public TmdbPersonDetailDTO buscarPessoaEmIngles(Long personId) {
        return restClient().get()
                .uri(uriBuilder -> uriBuilder
                        .path("/person/{id}")
                        .queryParam("api_key", properties.getApiKey())
                        .queryParam("language", "en-US")
                        .build(personId))
                .retrieve()
                .body(TmdbPersonDetailDTO.class);
    }

    public TmdbPersonDetailDTO buscarPessoaComFilmografia(Long personId) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/person/{id}")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .queryParam("append_to_response", "movie_credits,tv_credits")
                            .build(personId))
                    .retrieve()
                    .body(TmdbPersonDetailDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    /** uma coleção (saga) com todos os filmes, inclusive os anunciados: a página da franquia */
    public TmdbCollectionDetailDTO buscarColecao(Long collectionId) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/collection/{id}")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .build(collectionId))
                    .retrieve()
                    .body(TmdbCollectionDetailDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    /**
     * os títulos do filme em todas as línguas (original, traduções e alternativos), numa chamada só,
     * para a busca achar o filme pelo nome em qualquer idioma (TitulosAlternativos)
     */
    public TmdbTitulosDTO buscarTitulosDoFilme(Long tmdbId) {
        return restClient().get()
                .uri(uriBuilder -> uriBuilder
                        .path("/movie/{id}")
                        .queryParam("api_key", properties.getApiKey())
                        .queryParam("append_to_response", "alternative_titles,translations")
                        .build(tmdbId))
                .retrieve()
                .body(TmdbTitulosDTO.class);
    }

    public TmdbReleaseDatesDTO buscarDatasDeLancamento(Long tmdbId) {
        return restClient().get()
                .uri(uriBuilder -> uriBuilder
                        .path("/movie/{id}/release_dates")
                        .queryParam("api_key", properties.getApiKey())
                        .build(tmdbId))
                .retrieve()
                .body(TmdbReleaseDatesDTO.class);
    }

    public TmdbWatchProvidersDTO buscarOndeAssistir(Long tmdbId) {
        return restClient().get()
                .uri(uriBuilder -> uriBuilder
                        .path("/movie/{id}/watch/providers")
                        .queryParam("api_key", properties.getApiKey())
                        .build(tmdbId))
                .retrieve()
                .body(TmdbWatchProvidersDTO.class);
    }

    // ---- séries (mesma chave e mesmos limites do TMDB; nada a pagar) ----

    public TmdbTvListResponseDTO pesquisarSeries(String termo) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/search/tv")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .queryParam("include_adult", false)
                            .queryParam("query", termo)
                            .build())
                    .retrieve()
                    .body(TmdbTvListResponseDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    /** os títulos da série em todas as línguas, como buscarTitulosDoFilme */
    public TmdbTitulosDTO buscarTitulosDaSerie(Long tmdbId) {
        return restClient().get()
                .uri(uriBuilder -> uriBuilder
                        .path("/tv/{id}")
                        .queryParam("api_key", properties.getApiKey())
                        .queryParam("append_to_response", "alternative_titles,translations")
                        .build(tmdbId))
                .retrieve()
                .body(TmdbTitulosDTO.class);
    }

    /** as séries mais vistas da semana no TMDB */
    public TmdbTvListResponseDTO seriesEmAlta() {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/trending/tv/week")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .build())
                    .retrieve()
                    .body(TmdbTvListResponseDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    public TmdbTvListResponseDTO seriesMaisBemAvaliadas() {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/tv/top_rated")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .build())
                    .retrieve()
                    .body(TmdbTvListResponseDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    /** as séries com mais votos no TMDB (as mais conhecidas), 20 por página; base do catálogo de séries */
    public TmdbTvListResponseDTO seriesMaisVotadas(int pagina) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/discover/tv")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .queryParam("sort_by", "vote_count.desc")
                            .queryParam("page", pagina)
                            .build())
                    .retrieve()
                    .body(TmdbTvListResponseDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    /** detalhes da série com o elenco de todas as temporadas */
    public TmdbTvDetailDTO buscarSerie(Long tmdbId) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/tv/{id}")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .queryParam("append_to_response", "aggregate_credits")
                            .build(tmdbId))
                    .retrieve()
                    .body(TmdbTvDetailDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    /** só os dados da série, sem o elenco (Radar de Estreias) */
    public TmdbTvDetailDTO buscarSerieSemElenco(Long tmdbId) {
        return emPortugues(lingua -> restClient().get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/tv/{id}")
                            .queryParam("api_key", properties.getApiKey())
                            .queryParam("language", lingua)
                            .build(tmdbId))
                    .retrieve()
                    .body(TmdbTvDetailDTO.class),
                NomesEmPortugues::falta, NomesEmPortugues::completar);
    }

    /** as cenas da série (backdrops), sem filtro de pt-BR: as sem texto (null) são a maioria e as melhores */
    public TmdbMovieImagesDTO buscarImagensSerie(Long tmdbId) {
        return restClient().get()
                .uri(uriBuilder -> uriBuilder
                        .path("/tv/{id}/images")
                        .queryParam("api_key", properties.getApiKey())
                        .queryParam("include_image_language", "null,pt,en")
                        .build(tmdbId))
                .retrieve()
                .body(TmdbMovieImagesDTO.class);
    }

    public TmdbTvSeasonDTO buscarTemporada(Long tmdbId, int temporada) {
        return restClient().get()
                .uri(uriBuilder -> uriBuilder
                        .path("/tv/{id}/season/{season}")
                        .queryParam("api_key", properties.getApiKey())
                        .queryParam("language", "pt-BR")
                        .build(tmdbId, temporada))
                .retrieve()
                .body(TmdbTvSeasonDTO.class);
    }

    public TmdbWatchProvidersDTO buscarOndeAssistirSerie(Long tmdbId) {
        return restClient().get()
                .uri(uriBuilder -> uriBuilder
                        .path("/tv/{id}/watch/providers")
                        .queryParam("api_key", properties.getApiKey())
                        .build(tmdbId))
                .retrieve()
                .body(TmdbWatchProvidersDTO.class);
    }
}

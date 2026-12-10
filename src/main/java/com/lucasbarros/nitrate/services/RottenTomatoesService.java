package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.RottenTomatoesDTO;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import com.lucasbarros.nitrate.trakt.TraktClient;
import com.lucasbarros.nitrate.trakt.TraktProperties;
import com.lucasbarros.nitrate.trakt.dto.TraktRatingsDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * As notas do Rotten Tomatoes de filmes e séries, pela Trakt. Nada vai para o banco: fica em memória
 * por um dia (a nota muda devagar, com a chegada de críticas). A Trakt fora do ar, sem o título ou
 * sem a chave configurada nunca derruba a página: a resposta vem vazia e o front não mostra a nota.
 */
@Service
public class RottenTomatoesService {
    private static final Logger log = LoggerFactory.getLogger(RottenTomatoesService.class);

    private static final Duration VALIDADE = Duration.ofHours(24);
    // falhou (erro ou limite da Trakt): tenta de novo depois de um tempo, e não a cada visita
    private static final Duration VALIDADE_FALHA = Duration.ofHours(1);
    // passou do limite da chave (1.000 chamadas a cada 5 minutos): ninguém chama a Trakt por um tempo
    private static final Duration PAUSA_LIMITE = Duration.ofMinutes(5);

    @Autowired
    private TraktClient traktClient;

    @Autowired
    private TraktProperties properties;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private SeriesService seriesService;

    private record Chave(TraktClient.Tipo tipo, Long tmdbId) {}

    private record EmCache(RottenTomatoesDTO notas, Instant ate) {}

    private final Map<Chave, EmCache> cache = new ConcurrentHashMap<>();
    private volatile Instant pausadoAte = Instant.EPOCH;

    public RottenTomatoesDTO doFilme(Long id) {
        Movie filme = movieRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Filme não encontrado. Id: " + id));
        return notas(TraktClient.Tipo.FILME, filme.getTmdbId());
    }

    /** busca (com cache de 24h) direto pelo tmdbId, usado na curadoria de descoberta */
    public RottenTomatoesDTO doFilmePorTmdbId(Long tmdbId) {
        return notas(TraktClient.Tipo.FILME, tmdbId);
    }

    public RottenTomatoesDTO daSerie(Long id) {
        return notas(TraktClient.Tipo.SERIE, seriesService.buscar(id).getTmdbId());
    }

    private RottenTomatoesDTO notas(TraktClient.Tipo tipo, Long tmdbId) {
        if (!properties.configurado() || tmdbId == null) return RottenTomatoesDTO.vazio();

        Chave chave = new Chave(tipo, tmdbId);
        Instant agora = Instant.now();
        EmCache emCache = cache.get(chave);
        if (emCache != null && emCache.ate().isAfter(agora)) return emCache.notas();
        if (pausadoAte.isAfter(agora)) return emCache != null ? emCache.notas() : RottenTomatoesDTO.vazio();

        try {
            RottenTomatoesDTO notas = buscar(tipo, tmdbId);
            CacheLimitado.guardar(cache, chave, new EmCache(notas, agora.plus(VALIDADE)));
            return notas;
        } catch (RestClientException e) {
            if (e instanceof HttpClientErrorException.TooManyRequests) {
                pausadoAte = agora.plus(PAUSA_LIMITE);
                log.warn("Trakt: limite de chamadas atingido, pausando por {}", PAUSA_LIMITE);
            } else {
                log.warn("Trakt: falha ao buscar as notas de {} {}: {}", tipo, tmdbId, e.getMessage());
            }
            // a nota antiga (vencida) vale mais que nenhuma
            RottenTomatoesDTO notas = emCache != null ? emCache.notas() : RottenTomatoesDTO.vazio();
            CacheLimitado.guardar(cache, chave, new EmCache(notas, agora.plus(VALIDADE_FALHA)));
            return notas;
        }
    }

    private RottenTomatoesDTO buscar(TraktClient.Tipo tipo, Long tmdbId) {
        Long traktId = traktClient.buscarTraktId(tipo, tmdbId);
        if (traktId == null) return RottenTomatoesDTO.vazio();
        TraktRatingsDTO resposta = traktClient.buscarNotas(tipo, traktId);
        TraktRatingsDTO.RottenTomatoes rt = resposta == null ? null : resposta.getRottenTomatoes();
        if (rt == null || (rt.getRating() == null && rt.getUserRating() == null)) return RottenTomatoesDTO.vazio();
        return new RottenTomatoesDTO(
                rt.getRating(),
                rt.getRating() == null ? null : rt.getState(),
                rt.getUserRating(),
                rt.getUserRating() == null ? null : rt.getUserState(),
                rt.getLink());
    }
}

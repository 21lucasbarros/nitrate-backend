package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.entities.Actor;
import com.lucasbarros.nitrate.entities.Director;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.MovieCast;
import com.lucasbarros.nitrate.entities.Series;
import com.lucasbarros.nitrate.entities.UserAchievement;
import com.lucasbarros.nitrate.repositories.ActorRepository;
import com.lucasbarros.nitrate.repositories.DirectorRepository;
import com.lucasbarros.nitrate.repositories.FavoritePersonRepository;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.SeriesRepository;
import com.lucasbarros.nitrate.repositories.UserAchievementRepository;
import com.lucasbarros.nitrate.tmdb.TmdbClient;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbTvDetailDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static com.lucasbarros.nitrate.tmdb.NomesEmPortugues.latino;

/**
 * Os nomes passaram a vir em português e, sem tradução, em inglês (NomesEmPortugues) depois que
 * boa parte do acervo já existia: filmes, diretores, atores, séries, favoritos e conquistas foram
 * guardados com o nome no alfabeto original ("이창동"). Aqui buscamos de novo no TMDB só os que
 * estão fora do alfabeto latino, um por vez e salvando a cada um, então dá para interromper e
 * continuar depois. O que nem o TMDB tem em inglês continua como está.
 */
@Service
public class NomesEmPortuguesBackfillService {

    private static final Logger log = LoggerFactory.getLogger(NomesEmPortuguesBackfillService.class);
    private static final List<String> CONQUISTAS_DE_PESSOA = List.of(
            UserAchievement.FILMOGRAFIA_COMPLETA, UserAchievement.MAIOR_FAN, UserAchievement.ERA_COMPLETA);

    @Autowired private MovieRepository movieRepository;
    @Autowired private ActorRepository actorRepository;
    @Autowired private DirectorRepository directorRepository;
    @Autowired private SeriesRepository seriesRepository;
    @Autowired private FavoritePersonRepository favoritePersonRepository;
    @Autowired private UserAchievementRepository achievementRepository;
    @Autowired private TmdbClient tmdbClient;

    private final TransactionTemplate transacao;

    public NomesEmPortuguesBackfillService(PlatformTransactionManager transactionManager) {
        this.transacao = new TransactionTemplate(transactionManager);
    }

    public record ResultadoNomes(int filmesVerificados, int seriesVerificadas, int pessoasVerificadas, int restantes) {}

    /** roda em segundo plano (na inicialização), sem segurar a subida da API */
    @Async
    public void corrigirEmSegundoPlano(Duration orcamento) {
        try {
            ResultadoNomes resultado = corrigir(orcamento);
            int verificados = resultado.filmesVerificados() + resultado.seriesVerificadas() + resultado.pessoasVerificadas();
            if (verificados > 0) {
                log.info("nomes em português: {} filme(s), {} série(s) e {} pessoa(s) verificados, {} restante(s)",
                        resultado.filmesVerificados(), resultado.seriesVerificadas(), resultado.pessoasVerificadas(),
                        resultado.restantes());
            }
        } catch (Exception e) {
            log.warn("nomes em português: falha na correção em segundo plano: {}", e.getMessage());
        }
    }

    public ResultadoNomes corrigir(Duration orcamento) {
        Instant limite = Instant.now().plus(orcamento);

        // filmes com o título, o diretor ou alguém do elenco fora do alfabeto latino
        Map<Long, Long> filmes = new LinkedHashMap<>();
        for (Object[] linha : movieRepository.findTitulosEDiretores()) {
            String titulo = (String) linha[2];
            String diretor = (String) linha[3];
            if (!latino(titulo) || (diretor != null && !latino(diretor))) filmes.put((Long) linha[0], (Long) linha[1]);
        }
        List<Long> atores = actorRepository.findNomes().stream()
                .filter(linha -> !latino((String) linha[1]))
                .map(linha -> (Long) linha[0])
                .toList();
        if (!atores.isEmpty()) {
            for (Object[] linha : movieRepository.findComAtores(atores)) filmes.putIfAbsent((Long) linha[0], (Long) linha[1]);
        }

        Map<Long, Long> series = new LinkedHashMap<>();
        for (Object[] linha : seriesRepository.findNomesECriadores()) {
            String criadores = (String) linha[3];
            if (!latino((String) linha[2]) || (criadores != null && !latino(criadores))) series.put((Long) linha[0], (Long) linha[1]);
        }

        Set<Long> pessoas = new LinkedHashSet<>();
        for (Object[] linha : favoritePersonRepository.findNomes()) {
            if (!latino((String) linha[1])) pessoas.add((Long) linha[0]);
        }
        for (Object[] linha : achievementRepository.findNomesDePessoas(CONQUISTAS_DE_PESSOA)) {
            if (!latino((String) linha[1])) pessoas.add((Long) linha[0]);
        }

        int filmesVerificados = 0;
        for (Map.Entry<Long, Long> filme : filmes.entrySet()) {
            if (Instant.now().isAfter(limite)) break;
            try {
                TmdbMovieDetailDTO detalhe = tmdbClient.buscarDetalhesComCreditos(filme.getValue());
                transacao.executeWithoutResult(status -> corrigirFilme(filme.getKey(), detalhe));
            } catch (Exception e) {
                log.warn("nomes em português: falha no filme {} (tmdb {}): {}", filme.getKey(), filme.getValue(), e.getMessage());
            }
            filmesVerificados++;
        }

        int seriesVerificadas = 0;
        for (Map.Entry<Long, Long> serie : series.entrySet()) {
            if (Instant.now().isAfter(limite)) break;
            try {
                TmdbTvDetailDTO detalhe = tmdbClient.buscarSerieSemElenco(serie.getValue());
                transacao.executeWithoutResult(status -> corrigirSerie(serie.getKey(), detalhe));
            } catch (Exception e) {
                log.warn("nomes em português: falha na série {} (tmdb {}): {}", serie.getKey(), serie.getValue(), e.getMessage());
            }
            seriesVerificadas++;
        }

        int pessoasVerificadas = 0;
        for (Long tmdbId : pessoas) {
            if (Instant.now().isAfter(limite)) break;
            try {
                TmdbPersonDetailDTO pessoa = tmdbClient.buscarPessoa(tmdbId);
                if (pessoa != null && latino(pessoa.getName())) {
                    favoritePersonRepository.renomear(tmdbId, pessoa.getName());
                    achievementRepository.renomearPessoa(tmdbId, pessoa.getName(), CONQUISTAS_DE_PESSOA);
                }
            } catch (Exception e) {
                log.warn("nomes em português: falha na pessoa {}: {}", tmdbId, e.getMessage());
            }
            pessoasVerificadas++;
        }

        int restantes = filmes.size() - filmesVerificados + series.size() - seriesVerificadas + pessoas.size() - pessoasVerificadas;
        return new ResultadoNomes(filmesVerificados, seriesVerificadas, pessoasVerificadas, restantes);
    }

    private void corrigirFilme(Long id, TmdbMovieDetailDTO detalhe) {
        Movie filme = movieRepository.findById(id).orElse(null);
        if (filme == null) return;
        if (!latino(filme.getTitle()) && latino(detalhe.getTitle())) filme.setTitle(detalhe.getTitle());
        if (detalhe.getCredits() == null) return;

        // o diretor e os atores foram guardados pelo nome original: é por ele que achamos o novo
        Map<String, String> diretores = new HashMap<>();
        detalhe.getCredits().getCrew().stream()
                .filter(membro -> "Director".equals(membro.getJob()))
                .forEach(membro -> traducao(diretores, membro.getOriginalName(), membro.getName()));
        Map<String, String> elenco = new HashMap<>();
        detalhe.getCredits().getCast().forEach(membro -> traducao(elenco, membro.getOriginalName(), membro.getName()));

        Director diretor = filme.getDirector();
        if (diretor != null && diretores.containsKey(diretor.getName())) {
            filme.setDirector(renomear(diretor, diretores.get(diretor.getName())));
        }
        for (MovieCast membro : filme.getCast()) {
            Actor ator = membro.getActor();
            if (ator != null && elenco.containsKey(ator.getName())) membro.setActor(renomear(ator, elenco.get(ator.getName())));
        }
    }

    private static void traducao(Map<String, String> mapa, String original, String nome) {
        if (original != null && !latino(original) && latino(nome)) mapa.putIfAbsent(original, nome);
    }

    /**
     * Renomeia no lugar (vale para todos os filmes da pessoa de uma vez); se já existe alguém com o
     * nome novo (o nome é único), o filme passa a apontar para ele.
     */
    private Director renomear(Director diretor, String nome) {
        return directorRepository.findByName(nome).orElseGet(() -> {
            diretor.setName(nome);
            return diretor;
        });
    }

    private Actor renomear(Actor ator, String nome) {
        return actorRepository.findByName(nome).orElseGet(() -> {
            ator.setName(nome);
            return ator;
        });
    }

    private void corrigirSerie(Long id, TmdbTvDetailDTO detalhe) {
        Series serie = seriesRepository.findById(id).orElse(null);
        if (serie == null) return;
        if (!latino(serie.getName()) && latino(detalhe.getName())) serie.setName(detalhe.getName());
        if (serie.getCreators() != null && !latino(serie.getCreators())) {
            String criadores = detalhe.getCreatedBy().stream().map(TmdbTvDetailDTO.Creator::getName)
                    .filter(Objects::nonNull).collect(Collectors.joining(", "));
            if (!criadores.isEmpty()) serie.setCreators(criadores);
        }
    }
}

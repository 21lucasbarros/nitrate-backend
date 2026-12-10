package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import com.lucasbarros.nitrate.entities.FavoritePerson;
import com.lucasbarros.nitrate.entities.Genre;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.MovieCast;
import com.lucasbarros.nitrate.entities.RoleType;
import com.lucasbarros.nitrate.entities.TasteProfile;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.graph.ConnectionType;
import com.lucasbarros.nitrate.graph.MovieGraph;
import com.lucasbarros.nitrate.graph.MovieGraphCache;
import com.lucasbarros.nitrate.recommender.RecommendationEngine;
import com.lucasbarros.nitrate.recommender.RecommendationEvaluator;
import com.lucasbarros.nitrate.recommender.RecommendationEvaluator.Comparacao;
import com.lucasbarros.nitrate.recommender.RecommendationEvaluator.CorteTemporalProporcional;
import com.lucasbarros.nitrate.recommender.RecommendationEvaluator.CorteUltimosPositivos;
import com.lucasbarros.nitrate.recommender.RecommendationEvaluator.Metricas;
import com.lucasbarros.nitrate.recommender.RecommendationEvaluator.ModoCorte;
import com.lucasbarros.nitrate.recommender.RecommendationEvaluator.UsuarioHistorico;
import com.lucasbarros.nitrate.recommender.RecommendationResult;
import com.lucasbarros.nitrate.repositories.DismissedRecommendationRepository;
import com.lucasbarros.nitrate.repositories.FavoritePersonRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.TasteProfileRepository;
import com.lucasbarros.nitrate.repositories.UserRepository;
import com.lucasbarros.nitrate.services.RecommendationService.Ajustes;
import com.lucasbarros.nitrate.services.RecommendationService.Entrada;
import com.lucasbarros.nitrate.services.RecommendationService.Favorito;
import com.lucasbarros.nitrate.services.RecommendationService.Registro;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import com.lucasbarros.nitrate.taste.TasteMatcher.Preferencias;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Mede a recomendação com o próprio histórico do Nitrate: para cada pessoa, esconde os últimos
 * filmes que ela curtiu, recomenda com o diário de antes deles e confere os resultados com
 * Precision@12, Recall@12, NDCG@12, HitRate@12, MRR, diversidade intra-lista (ILD), cobertura
 * do catálogo e novidade. Cada parte pode ser desligada (`sem`) ou comparada contra o baseline.
 */
@Service
public class RecommendationEvaluationService {

    private static final int TOP_N = RecommendationEvaluator.TOP_K_PADRAO;

    /** o que dá para desligar além dos tipos de conexão (ConnectionType) */
    public enum Parte { PESO_SEMENTES, NEGATIVOS, NOTA_TMDB, MMR, SEMENTES_HIBRIDAS, CONTROLE_FAVORITOS }

    public record Resultado(int pessoasAvaliadas, int filmesEscondidosPorPessoa,
                            double acertoEm12, double precisionEm12, double recallEm12,
                            double ndcgEm12, double mrr, double diversidadeIntraLista,
                            double coberturaDoCatalogo, double novidade,
                            double maxMesmoAtorPrincipal, double maxMesmoDiretor,
                            double mediaDeRecomendacoes, List<String> desligado, long milissegundos) {}

    public record ItemComparado(int posicao, Long movieId, String title, Integer releaseYear,
                                String director, List<String> leadActors, List<String> genres,
                                double score, String explanation, List<String> reasons) {}

    public record ResumoLista(double diversidadeIntraLista, double novidade,
                              int maxMesmoAtorPrincipal, int maxMesmoDiretor,
                              List<ItemComparado> recomendacoes) {}

    public record ComparacaoUsuario(String username, int totalRegistros, int totalFilmesDistintos,
                                    ResumoLista baseline, ResumoLista fase1, int filmesEmComumNoTop12,
                                    Comparacao temporal8020, Map<String, Metricas> ablacao8020,
                                    Comparacao ultimos5Escondidos) {}

    @Autowired private UserRepository userRepository;
    @Autowired private ReviewRepository reviewRepository;
    @Autowired private TasteProfileRepository tasteProfileRepository;
    @Autowired private FavoritePersonRepository favoritePersonRepository;
    @Autowired private DismissedRecommendationRepository dismissedRepository;
    @Autowired private RecommendationService recommendationService;
    @Autowired private MovieGraphCache graphCache;

    /**
     * @param desligar nomes de ConnectionType (CO_LIKED, GENRE, ...) ou de Parte (NEGATIVOS, MMR, ...)
     * @param escondidos quantos dos últimos filmes curtidos de cada pessoa esconder
     * @param maxPessoas limite de pessoas avaliadas (as primeiras por id, para dar sempre o mesmo grupo)
     */
    @Transactional(readOnly = true)
    public Resultado avaliar(Collection<String> desligar, int escondidos, int maxPessoas) {
        Set<ConnectionType> tipos = EnumSet.noneOf(ConnectionType.class);
        Set<Parte> partes = EnumSet.noneOf(Parte.class);
        for (String nome : desligar) {
            String n = nome.trim().toUpperCase(Locale.ROOT);
            if (n.isEmpty()) continue;
            try {
                tipos.add(ConnectionType.valueOf(n));
            } catch (IllegalArgumentException e) {
                try {
                    partes.add(Parte.valueOf(n));
                } catch (IllegalArgumentException e2) {
                    throw new ValidacaoException("Não sei desligar \"" + nome + "\". Use um ConnectionType "
                            + List.of(ConnectionType.values()) + " ou " + List.of(Parte.values()));
                }
            }
        }
        Ajustes ajustes = new Ajustes(
                new RecommendationEngine.Opcoes(
                        !partes.contains(Parte.PESO_SEMENTES),
                        !partes.contains(Parte.NEGATIVOS),
                        !partes.contains(Parte.NOTA_TMDB),
                        !partes.contains(Parte.CONTROLE_FAVORITOS)),
                tipos,
                true,
                !partes.contains(Parte.MMR),
                !partes.contains(Parte.SEMENTES_HIBRIDAS));

        MovieGraph grafo = graphCache.obter();
        List<UsuarioHistorico> usuarios = carregarHistoricos();
        Metricas m = new RecommendationEvaluator(recommendationService)
                .avaliar(usuarios, grafo, ajustes, new CorteUltimosPositivos(escondidos), TOP_N, maxPessoas);

        List<String> desligado = new ArrayList<>();
        tipos.forEach(t -> desligado.add(t.name()));
        partes.forEach(p -> desligado.add(p.name()));
        return new Resultado(
                m.pessoasAvaliadas(), escondidos,
                m.acertoEmK(), m.precisionEmK(), m.recallEmK(),
                m.ndcgEmK(), m.mrr(), m.diversidadeIntraLista(),
                m.coberturaDoCatalogo(), m.novidade(),
                m.maxMesmoAtorPrincipal(), m.maxMesmoDiretor(),
                m.mediaDeRecomendacoes(), desligado, m.milissegundos());
    }

    /** Compara o algoritmo baseline (v1) com a versão atual sobre exatamente os mesmos históricos. */
    @Transactional(readOnly = true)
    public Comparacao compararComBaseline(int escondidos, int maxPessoas, Double fracaoTreino) {
        MovieGraph grafo = graphCache.obter();
        List<UsuarioHistorico> usuarios = carregarHistoricos();
        ModoCorte modo = (fracaoTreino != null && fracaoTreino > 0.1 && fracaoTreino < 0.95)
                ? new CorteTemporalProporcional(fracaoTreino, 15)
                : new CorteUltimosPositivos(escondidos);
        return new RecommendationEvaluator(recommendationService).comparar(
                usuarios, grafo, Ajustes.BASELINE, Ajustes.PADRAO,
                modo, TOP_N, maxPessoas);
    }

    /**
     * Comparação detalhada Baseline vs. Fase 1 para um perfil real específico:
     * devolve as duas listas completas de 12 filmes (como na home), métricas de diversidade/concentração
     * e simulação temporal (80/20 com ablação + últimos 5 filmes positivos escondidos) sem vazamento.
     */
    @Transactional(readOnly = true)
    public ComparacaoUsuario compararUsuario(String username) {
        User user = userRepository.findFirstByUsernameIgnoreCase(username.trim())
                .orElseThrow(() -> new ResourceNotFoundException("Usuário não encontrado: " + username));
        MovieGraph grafo = graphCache.obter();

        List<Registro> registros = new ArrayList<>();
        Set<Long> distintos = new HashSet<>();
        for (Object[] linha : reviewRepository.findRegistrosParaRecomendacao(user)) {
            Registro r = new Registro((Long) linha[0], (Double) linha[1], Boolean.TRUE.equals(linha[2]),
                    (LocalDate) linha[3], (Instant) linha[4]);
            registros.add(r);
            distintos.add(r.movieId());
        }
        TasteProfile gosto = tasteProfileRepository.findById(user.getId()).orElse(null);
        List<Long> sementesQuiz = gosto == null ? List.of() : new ArrayList<>(gosto.getSeedMovieIds());
        Preferencias prefs = gosto == null ? null : Preferencias.de(gosto.getGenres(), gosto.getAnswers());
        List<Favorito> favoritos = favoritePersonRepository.findByUserOrderByPositionAsc(user).stream()
                .map(f -> new Favorito(f.getKind() == FavoritePerson.Kind.ACTOR, f.getName()))
                .toList();
        List<Long> dispensados = dismissedRepository.findMovieIdsByUser(user);

        Entrada entradaAtual = new Entrada(user.getId(), registros, sementesQuiz, prefs, favoritos, dispensados);
        List<RecommendationResult> listaBaseline = recommendationService.calcular(entradaAtual, Ajustes.BASELINE, grafo);
        List<RecommendationResult> listaFase1 = recommendationService.calcular(entradaAtual, Ajustes.PADRAO, grafo);

        Set<Long> idsBaseline = new HashSet<>();
        listaBaseline.forEach(r -> idsBaseline.add(r.getMovie().getId()));
        int emComum = (int) listaFase1.stream().filter(r -> idsBaseline.contains(r.getMovie().getId())).count();

        UsuarioHistorico historico = new UsuarioHistorico(user.getId(), registros, sementesQuiz, prefs, favoritos, dispensados);
        List<UsuarioHistorico> listaUnica = List.of(historico);
        RecommendationEvaluator evaluator = new RecommendationEvaluator(recommendationService);

        CorteTemporalProporcional corte8020 = new CorteTemporalProporcional(0.80, 15);
        Comparacao comp8020 = evaluator.comparar(listaUnica, grafo, Ajustes.BASELINE, Ajustes.PADRAO, corte8020, TOP_N, 1);

        Map<String, Metricas> ablacao = new LinkedHashMap<>();
        ablacao.put("soMmr", evaluator.avaliar(listaUnica, grafo,
                new Ajustes(RecommendationEngine.Opcoes.BASELINE, Set.of(), true, true, false), corte8020, TOP_N, 1));
        ablacao.put("soSementesHibridas", evaluator.avaliar(listaUnica, grafo,
                new Ajustes(RecommendationEngine.Opcoes.BASELINE, Set.of(), true, false, true), corte8020, TOP_N, 1));
        ablacao.put("soControleFavoritos", evaluator.avaliar(listaUnica, grafo,
                new Ajustes(RecommendationEngine.Opcoes.PADRAO, Set.of(), true, false, false), corte8020, TOP_N, 1));

        Comparacao compUltimos5 = evaluator.comparar(listaUnica, grafo, Ajustes.BASELINE, Ajustes.PADRAO,
                new CorteUltimosPositivos(5), TOP_N, 1);

        return new ComparacaoUsuario(
                user.getUsername(),
                registros.size(),
                distintos.size(),
                resumirLista(listaBaseline, grafo),
                resumirLista(listaFase1, grafo),
                emComum,
                comp8020,
                ablacao,
                compUltimos5
        );
    }

    private static ResumoLista resumirLista(List<RecommendationResult> resultados, MovieGraph grafo) {
        List<Movie> filmes = resultados.stream().map(RecommendationResult::getMovie).toList();
        double ild = arredondar(RecommendationEvaluator.calcularIld(filmes, grafo, null));

        int totalUsuarios = Math.max(1, grafo.totalUsuariosComCurtidas());
        double maxBits = Math.log(totalUsuarios + 2.0) / Math.log(2.0);
        double somaNovidade = 0.0;
        for (Movie m : filmes) {
            double prob = (grafo.totalCurtidas(m.getId()) + 1.0) / (totalUsuarios + 2.0);
            somaNovidade += Math.min(1.0, (-Math.log(prob) / Math.log(2.0)) / maxBits);
        }
        double novidade = filmes.isEmpty() ? 0.0 : arredondar(somaNovidade / filmes.size());

        List<ItemComparado> itens = new ArrayList<>(resultados.size());
        for (int i = 0; i < resultados.size(); i++) {
            RecommendationResult r = resultados.get(i);
            Movie m = r.getMovie();
            List<String> protagonistas = m.getCast().stream()
                    .filter(c -> c.getRole() == RoleType.PROTAGONIST && c.getActor() != null)
                    .map(c -> c.getActor().getName())
                    .toList();
            List<String> generos = m.getGenres().stream().map(Genre::getName).sorted().toList();
            itens.add(new ItemComparado(
                    i + 1,
                    m.getId(),
                    m.getTitle(),
                    m.getReleaseYear(),
                    m.getDirector() == null ? null : m.getDirector().getName(),
                    protagonistas,
                    generos,
                    r.getScore(),
                    r.getExplanation(),
                    r.getReasons()
            ));
        }

        return new ResumoLista(
                ild,
                novidade,
                RecommendationEvaluator.maxMesmoAtorPrincipal(filmes),
                RecommendationEvaluator.maxMesmoDiretor(filmes),
                itens
        );
    }

    private static double arredondar(double valor) {
        return Math.round(valor * 10000.0) / 10000.0;
    }

    private List<UsuarioHistorico> carregarHistoricos() {
        Map<Long, List<Registro>> porPessoa = new TreeMap<>();
        for (Object[] linha : reviewRepository.findTodosRegistrosParaRecomendacao()) {
            porPessoa.computeIfAbsent((Long) linha[0], k -> new ArrayList<>()).add(new Registro((Long) linha[1],
                    (Double) linha[2], Boolean.TRUE.equals(linha[3]), (LocalDate) linha[4], (Instant) linha[5]));
        }
        Map<Long, TasteProfile> gostos = new HashMap<>();
        for (TasteProfile gosto : tasteProfileRepository.findAll()) gostos.put(gosto.getId(), gosto);
        Map<Long, List<Favorito>> favoritos = new HashMap<>();
        for (FavoritePerson f : favoritePersonRepository.findAll()) {
            favoritos.computeIfAbsent(f.getUser().getId(), k -> new ArrayList<>())
                    .add(new Favorito(f.getKind() == FavoritePerson.Kind.ACTOR, f.getName()));
        }

        List<UsuarioHistorico> usuarios = new ArrayList<>(porPessoa.size());
        for (Map.Entry<Long, List<Registro>> entry : porPessoa.entrySet()) {
            Long userId = entry.getKey();
            TasteProfile gosto = gostos.get(userId);
            usuarios.add(new UsuarioHistorico(
                    userId,
                    entry.getValue(),
                    gosto == null ? List.of() : new ArrayList<>(gosto.getSeedMovieIds()),
                    gosto == null ? null : Preferencias.de(gosto.getGenres(), gosto.getAnswers()),
                    favoritos.getOrDefault(userId, List.of()),
                    List.of()
            ));
        }
        return usuarios;
    }
}

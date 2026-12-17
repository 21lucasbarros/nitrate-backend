package com.lucasbarros.nitrate.services;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import com.lucasbarros.nitrate.dto.RecommendationRequestDTO;
import com.lucasbarros.nitrate.dto.RecommendationResultDTO;
import com.lucasbarros.nitrate.entities.DismissedRecommendation;
import com.lucasbarros.nitrate.entities.FavoritePerson;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.TasteProfile;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.graph.ConnectionType;
import com.lucasbarros.nitrate.graph.MovieGraph;
import com.lucasbarros.nitrate.graph.MovieGraphCache;
import com.lucasbarros.nitrate.recommender.MmrDiversifier;
import com.lucasbarros.nitrate.recommender.PersonAffinityProfile;
import com.lucasbarros.nitrate.recommender.RecommendationEngine;
import com.lucasbarros.nitrate.recommender.RecommendationExplainer;
import com.lucasbarros.nitrate.recommender.RecommendationExplainer.Contexto;
import com.lucasbarros.nitrate.recommender.RecommendationExplainer.NivelSinal;
import com.lucasbarros.nitrate.recommender.RecommendationResult;
import com.lucasbarros.nitrate.recommender.SeedSelector;
import com.lucasbarros.nitrate.recommender.UserPreferences;
import com.lucasbarros.nitrate.recommender.hybrid.CandidateSource;
import com.lucasbarros.nitrate.recommender.hybrid.HybridRecommendationEngine;
import com.lucasbarros.nitrate.recommender.hybrid.MovieFeatures;
import com.lucasbarros.nitrate.recommender.hybrid.PostgresCandidateSource;
import com.lucasbarros.nitrate.recommender.hybrid.UserHistoryInput;
import com.lucasbarros.nitrate.recommender.hybrid.UserHistoryInput.FavoritePersonSignal;
import com.lucasbarros.nitrate.recommender.hybrid.UserHistoryInput.ReviewSignal;
import com.lucasbarros.nitrate.repositories.DismissedRecommendationRepository;
import com.lucasbarros.nitrate.repositories.FavoriteFilmRepository;
import com.lucasbarros.nitrate.repositories.FavoritePersonRepository;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.TasteProfileRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.WatchlistRepository;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import com.lucasbarros.nitrate.taste.TasteMatcher;
import com.lucasbarros.nitrate.taste.TasteMatcher.Preferencias;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class RecommendationService {
    private static final int PREFERENCIAS_MAX = 200; // por lista, no POST /recommendations
    private static final int TOP_N_PADRAO = 5;
    private static final int TOP_N_USUARIO = 12;
    private static final double NOTA_MINIMA_SEMENTE = 3.5;
    private static final int MAX_SEMENTES = 5;
    // nota de até 2 (sem curtida) é rejeição: pesa contra os parecidos
    private static final double NOTA_MAXIMA_REJEICAO = 2.0;
    private static final int MAX_REJEITADOS = 10;
    private static final int MAX_DISPENSADOS_COMO_SINAL = 20;
    private static final int MAX_POR_DIRETOR = 2;
    private static final int MAX_POR_FRANQUIA = 2;
    // a semente vista hoje vale o dobro da vista há muito tempo; a diferença cai pela metade em ~4 meses
    private static final double DIAS_RECENCIA = 180;
    private static final double PESO_SEMENTE_DO_QUESTIONARIO = 0.8;
    private static final double PESO_SEMENTE_SEM_NOTA = 0.8;
    private static final Duration VALIDADE_CACHE = Duration.ofMinutes(10);
    // empurrão para os filmes que combinam com as respostas do questionário de gostos
    private static final double BONUS_GOSTO = 1.25;

    /** uma linha do diário, só com o que a recomendação usa */
    public record Registro(Long movieId, Double rating, boolean liked, LocalDate watchedOn, Instant createdAt) {
        public LocalDate data() {
            return watchedOn != null ? watchedOn : createdAt.atZone(ZoneOffset.UTC).toLocalDate();
        }

        public boolean positivo() {
            return liked || (rating != null && rating >= NOTA_MINIMA_SEMENTE);
        }
    }

    public record Favorito(boolean ator, String nome) {}

    /** tudo o que a recomendação precisa saber da pessoa, já lido do banco */
    public record Entrada(Long userId, List<Registro> registros, List<Long> sementesDoQuestionario,
                          Preferencias gosto, List<Favorito> favoritos, List<Long> dispensados) {}

    /** o que pode ser desligado na medição; na home vai tudo ligado */
    public record Ajustes(RecommendationEngine.Opcoes engine, Set<ConnectionType> tiposDesligados,
                          boolean ignorarCurtidasDaPessoa, boolean diversificacaoMmr, boolean sementesHibridas) {
        public static final Ajustes PADRAO = new Ajustes(RecommendationEngine.Opcoes.PADRAO, Set.of(), false, true, true);
        public static final Ajustes BASELINE = new Ajustes(RecommendationEngine.Opcoes.BASELINE, Set.of(), false, false, false);

        public Ajustes(RecommendationEngine.Opcoes engine, Set<ConnectionType> tiposDesligados,
                       boolean ignorarCurtidasDaPessoa) {
            this(engine, tiposDesligados, ignorarCurtidasDaPessoa, true, true);
        }
    }

    private final SeedSelector seedSelector = new SeedSelector();
    private final MmrDiversifier mmrDiversifier = new MmrDiversifier();
    private final RecommendationExplainer explainer = new RecommendationExplainer();

    private record RecomendacoesEmCache(List<RecommendationResultDTO> resultado, Instant em) {}

    // Cache Caffeine com single-flight por userId (cache.get(id, loader)) para eliminar cache stampede sob concorrência
    private final Cache<Long, RecomendacoesEmCache> cache = Caffeine.newBuilder()
            .maximumSize(5_000)
            .expireAfterWrite(VALIDADE_CACHE)
            .build();

    private volatile HybridRecommendationEngine hybridEngine;

    @Autowired
    private MovieGraphCache graphCache;

    @Autowired
    private PostgresCandidateSource postgresCandidateSource;

    @Autowired
    private ReviewRepository reviewRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private FavoriteFilmRepository favoriteFilmRepository;

    @Autowired
    private FavoritePersonRepository favoritePersonRepository;

    @Autowired
    private WatchlistRepository watchlistRepository;

    @Autowired
    private TasteProfileRepository tasteProfileRepository;

    @Autowired
    private DismissedRecommendationRepository dismissedRepository;

    @Autowired
    private TasteMatcher tasteMatcher;

    /**
     * Recomendações personalizadas pelo motor híbrido multi-estágio (PostgreSQL indexado + Caffeine),
     * sem carregar o catálogo inteiro na RAM. Considera todo o histórico, calibração pessoal de notas,
     * Top 5 favoritos, reassistidos, watchlist, afinidades positivas/negativas, franquias e comunidade.
     */
    public List<RecommendationResultDTO> recomendarParaUsuario(User user) {
        RecomendacoesEmCache emCache = cache.get(user.getId(), id -> {
            List<RecommendationResultDTO> resultado = calcularHibrido(
                    lerEntradaHibrida(user), postgresCandidateSource, TOP_N_USUARIO, null).stream()
                    .map(RecommendationResultDTO::new)
                    .toList();
            return new RecomendacoesEmCache(resultado, Instant.now());
        });
        return emCache == null ? List.of() : emCache.resultado();
    }

    /** Executa o motor híbrido completo (Estágios 0 -> 1 -> 2 -> 3 -> Explainer) sobre qualquer CandidateSource. */
    public List<RecommendationResult> calcularHibrido(UserHistoryInput input,
                                                      CandidateSource source,
                                                      int limit,
                                                      Long ignoreUserId) {
        HybridRecommendationEngine engine = hybridEngine;
        if (engine == null) {
            engine = new HybridRecommendationEngine(tasteMatcher);
            hybridEngine = engine;
        }
        return engine.recommend(input, source, limit, ignoreUserId);
    }

    /** Lê todos os sinais do usuário no banco para o motor híbrido (sem texto de reviews). */
    public UserHistoryInput lerEntradaHibrida(User user) {
        List<ReviewSignal> reviews = new ArrayList<>();
        for (Object[] linha : reviewRepository.findRegistrosHibridosParaRecomendacao(user)) {
            reviews.add(new ReviewSignal(
                    (Long) linha[0],
                    (Double) linha[1],
                    Boolean.TRUE.equals(linha[2]),
                    Boolean.TRUE.equals(linha[3]),
                    (LocalDate) linha[4],
                    (Instant) linha[5]
            ));
        }
        List<Long> favoriteFilmIds = favoriteFilmRepository.findMovieIdsByUser(user);
        List<FavoritePersonSignal> favoritePeople = favoritePersonRepository.findSinaisParaRecomendacao(user).stream()
                .map(l -> new FavoritePersonSignal(
                        l[0] == FavoritePerson.Kind.ACTOR,
                        (Long) l[1],
                        (String) l[2],
                        (Integer) l[3]
                ))
                .toList();
        List<Long> watchlistIds = watchlistRepository.findIdsParaDescoberta(user).stream()
                .map(l -> (Long) l[0])
                .toList();
        List<Long> dismissedIds = dismissedRepository.findMovieIdsByUser(user);
        TasteProfile gosto = tasteProfileRepository.findById(user.getId()).orElse(null);

        return new UserHistoryInput(
                user.getId(),
                reviews,
                favoriteFilmIds,
                favoritePeople,
                watchlistIds,
                dismissedIds,
                gosto == null ? List.of() : new ArrayList<>(gosto.getSeedMovieIds()),
                gosto == null ? null : Preferencias.de(gosto.getGenres(), gosto.getAnswers())
        );
    }

    /** o diário ou os favoritos da pessoa mudaram: a próxima visita recalcula as recomendações */
    public void invalidar(Long userId) {
        cache.invalidate(userId);
    }

    /** descarta o cache de todos os usuários (ex.: após recalcular similaridades em lote) */
    public void invalidarTodos() {
        cache.invalidateAll();
    }

    /** "não tenho interesse": o filme some das recomendações e pesa contra os parecidos com ele */
    @Transactional
    public void dispensar(User user, Long movieId) {
        Movie filme = movieRepository.findById(movieId)
                .orElseThrow(() -> new ResourceNotFoundException("Filme não encontrado. Id: " + movieId));
        if (!dismissedRepository.existsByUserAndMovie(user, filme)) {
            dismissedRepository.save(new DismissedRecommendation(user, filme));
        }
        invalidar(user.getId());
    }

    @Transactional
    public void desfazerDispensa(User user, Long movieId) {
        dismissedRepository.deleteByUserAndMovieId(user, movieId);
        invalidar(user.getId());
    }

    private Entrada lerEntrada(User user) {
        List<Registro> registros = new ArrayList<>();
        for (Object[] linha : reviewRepository.findRegistrosParaRecomendacao(user)) {
            registros.add(new Registro((Long) linha[0], (Double) linha[1], Boolean.TRUE.equals(linha[2]),
                    (LocalDate) linha[3], (Instant) linha[4]));
        }
        TasteProfile gosto = tasteProfileRepository.findById(user.getId()).orElse(null);
        List<Favorito> favoritos = favoritePersonRepository.findByUserOrderByPositionAsc(user).stream()
                .map(f -> new Favorito(f.getKind() == FavoritePerson.Kind.ACTOR, f.getName()))
                .toList();
        return new Entrada(user.getId(), registros,
                gosto == null ? List.of() : new ArrayList<>(gosto.getSeedMovieIds()),
                gosto == null ? null : Preferencias.de(gosto.getGenres(), gosto.getAnswers()),
                favoritos,
                dismissedRepository.findMovieIdsByUser(user));
    }

    /** o cálculo inteiro, sem banco: a home e a medição (RecommendationEvaluationService) passam por aqui */
    public List<RecommendationResult> calcular(Entrada entrada, Ajustes ajustes, MovieGraph grafo) {
        // do mais recente para o mais antigo pela data em que assistiu (o import do Letterboxd
        // cria tudo no mesmo instante, então a data de registro não diz nada); sem data, vai pro fim
        List<Registro> registros = new ArrayList<>(entrada.registros());
        registros.sort(Comparator.comparing(Registro::watchedOn, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Registro::createdAt, Comparator.reverseOrder()));

        LocalDate hoje = LocalDate.now();
        Set<Long> jaRegistrados = new HashSet<>();
        Map<Long, Double> sementes = new LinkedHashMap<>();
        Map<Long, Double> semNota = new LinkedHashMap<>();
        Map<Long, NivelSinal> sinaisPorFilme = new HashMap<>();
        List<Long> rejeitados = new ArrayList<>();
        Set<Long> filmesComOpiniaoRecente = new HashSet<>();
        for (Registro registro : registros) {
            Long id = registro.movieId();
            jaRegistrados.add(id);
            if (registro.positivo()) {
                filmesComOpiniaoRecente.add(id);
                sinaisPorFilme.putIfAbsent(id, classificarSinalPositivo(registro));
                if (!ajustes.sementesHibridas() && sementes.size() < MAX_SEMENTES) {
                    sementes.putIfAbsent(id, pesoDaSemente(registro, hoje));
                }
            } else if (registro.rating() == null) {
                sinaisPorFilme.putIfAbsent(id, NivelSinal.ASSISTIU);
                if (semNota.size() < MAX_SEMENTES) semNota.putIfAbsent(id, PESO_SEMENTE_SEM_NOTA * recencia(registro, hoje));
            } else if (registro.rating() <= NOTA_MAXIMA_REJEICAO) {
                // só vira rejeição se a opinião mais recente desse filme ainda não foi positiva
                if (filmesComOpiniaoRecente.add(id) && rejeitados.size() < MAX_REJEITADOS) {
                    rejeitados.add(id);
                }
            } else {
                filmesComOpiniaoRecente.add(id);
            }
        }
        int curtidasReais;
        if (ajustes.sementesHibridas()) {
            SeedSelector.Resultado selecionadas = seedSelector.selecionar(registros, grafo, hoje);
            sementes = selecionadas.sementes();
            curtidasReais = selecionadas.curtidasReais();
        } else {
            curtidasReais = sementes.size();
        }
        // um filme reassistido e curtido da segunda vez não é rejeição
        rejeitados.removeAll(sementes.keySet());

        // questionário do onboarding: os filmes que a pessoa marcou completam as vagas de semente.
        // Conforme ela curte filmes de verdade, eles perdem espaço até sumirem
        Preferencias prefs = entrada.gosto();
        boolean temGosto = prefs != null && !prefs.vazia();
        // disse que já viu: não faz sentido recomendar
        jaRegistrados.addAll(entrada.sementesDoQuestionario());
        for (Long id : entrada.sementesDoQuestionario()) {
            sinaisPorFilme.putIfAbsent(id, NivelSinal.QUESTIONARIO);
            if (sementes.size() >= MAX_SEMENTES) break;
            sementes.putIfAbsent(id, PESO_SEMENTE_DO_QUESTIONARIO);
        }
        if (sementes.isEmpty()) {
            sementes = semNota;
        }

        // "não tenho interesse": some do resultado, e os mais recentes pesam contra os parecidos
        jaRegistrados.addAll(entrada.dispensados());
        rejeitados.addAll(entrada.dispensados().subList(0, Math.min(MAX_DISPENSADOS_COMO_SINAL, entrada.dispensados().size())));

        UserPreferences preferencias = new UserPreferences();
        for (Map.Entry<Long, Double> semente : sementes.entrySet()) {
            Movie filme = grafo.getMovie(semente.getKey());
            if (filme != null) {
                preferencias.addLikedMovie(filme, semente.getValue());
            }
        }
        if (preferencias.getLikedMovies().isEmpty()) {
            // nenhum filme para guiar o grafo: se respondeu o questionário, vão os que mais combinam
            if (!temGosto) return new ArrayList<>();
            return porGosto(prefs, grafo, comNaoLancados(jaRegistrados, grafo), TOP_N_USUARIO);
        }
        for (Long id : rejeitados) {
            Movie filme = grafo.getMovie(id);
            if (filme != null) preferencias.addDislikedMovie(filme);
        }
        // atores e diretores favoritos do perfil: filmes ligados a eles ganham peso extra
        for (Favorito favorito : entrada.favoritos()) {
            if (favorito.ator()) {
                preferencias.addFavoriteActor(favorito.nome());
            } else {
                preferencias.addFavoriteDirector(favorito.nome());
            }
        }
        PersonAffinityProfile perfilAfinidade = PersonAffinityProfile.construir(registros, grafo, hoje);
        if (ajustes.engine().controleFavoritos()) {
            preferencias.setAffinityProfile(perfilAfinidade);
        }
        for (ConnectionType tipo : ajustes.tiposDesligados()) {
            preferencias.setConnectionTypeMultipliers(tipo, 0);
        }
        if (ajustes.ignorarCurtidasDaPessoa()) {
            preferencias.setIgnoredUserId(entrada.userId());
        }

        // pede mais que o necessário porque os já registrados (mas não curtidos), os que ainda não
        // estrearam e os que forem reordenados/descartados na diversificação precisam de folga
        List<RecommendationResult> resultados = new RecommendationEngine(grafo, ajustes.engine())
                .recommend(preferencias, TOP_N_USUARIO * 8 + jaRegistrados.size());
        resultados = resultados.stream().filter(r -> r.getMovie().jaEstreou()).toList();
        Map<Long, String> motivoQuizPorFilme = new HashMap<>();
        if (temGosto) {
            resultados = comEmpurrao(resultados, prefs, curtidasReais, motivoQuizPorFilme);
        }

        Long ignorarUsuario = ajustes.ignorarCurtidasDaPessoa() ? entrada.userId() : null;
        List<RecommendationResult> escolhidos = ajustes.diversificacaoMmr()
                ? mmrDiversifier.selecionar(resultados, jaRegistrados, grafo, TOP_N_USUARIO, ignorarUsuario)
                : variados(resultados, jaRegistrados);
        if (temGosto && curtidasReais < MAX_SEMENTES) {
            escolhidos = garantirGosto(escolhidos, prefs, grafo, comNaoLancados(jaRegistrados, grafo));
        }
        // gera justificativas personalizadas somente sobre a lista final (sem afetar pontuação ou ordem)
        return explainer.explicar(escolhidos, new Contexto(sinaisPorFilme, perfilAfinidade, motivoQuizPorFilme));
    }

    private static NivelSinal classificarSinalPositivo(Registro registro) {
        if (registro.rating() != null && (registro.rating() >= 5.0 || (registro.rating() >= 4.5 && registro.liked()))) {
            return NivelSinal.ADOROU;
        }
        return NivelSinal.AVALIOU_BEM;
    }

    /**
     * Quanto uma semente pesa: a nota (5 estrelas vale mais que 3,5; a curtida soma) e quão recente
     * ela é (o filme de ontem diz mais do gosto de agora que o de dois anos atrás).
     */
    public static double pesoDaSemente(Registro registro, LocalDate hoje) {
        double nota = registro.rating() != null ? 0.4 + 0.15 * registro.rating() : 1.0; // 3,5 → 0,93; 5 → 1,15
        if (registro.liked() && registro.rating() != null) nota += 0.1;
        return nota * recencia(registro, hoje);
    }

    private static double recencia(Registro registro, LocalDate hoje) {
        long dias = Math.max(0, ChronoUnit.DAYS.between(registro.data(), hoje));
        return 0.5 + 0.5 * Math.exp(-dias / DIAS_RECENCIA);
    }

    /**
     * Os TOP_N_USUARIO primeiros, sem os já registrados e com variedade: sem limite, um diretor ou
     * uma saga que a pessoa ama ocupa a home inteira.
     */
    private List<RecommendationResult> variados(List<RecommendationResult> resultados, Set<Long> jaRegistrados) {
        Map<String, Integer> porDiretor = new HashMap<>();
        Map<String, Integer> porFranquia = new HashMap<>();
        Set<Long> vistos = new HashSet<>();
        List<RecommendationResult> escolhidos = new ArrayList<>();
        for (RecommendationResult resultado : resultados) {
            Movie filme = resultado.getMovie();
            if (jaRegistrados.contains(filme.getId()) || !vistos.add(filme.getId())) continue;

            String diretor = filme.getDirector() != null ? filme.getDirector().getName().toLowerCase() : null;
            String franquia = filme.getFranchise() != null ? filme.getFranchise().getName().toLowerCase() : null;
            if (diretor != null && porDiretor.getOrDefault(diretor, 0) >= MAX_POR_DIRETOR) continue;
            if (franquia != null && porFranquia.getOrDefault(franquia, 0) >= MAX_POR_FRANQUIA) continue;
            if (diretor != null) porDiretor.merge(diretor, 1, Integer::sum);
            if (franquia != null) porFranquia.merge(franquia, 1, Integer::sum);

            escolhidos.add(resultado);
            if (escolhidos.size() == TOP_N_USUARIO) break;
        }
        return escolhidos;
    }

    /**
     * O que combina com as respostas sobe, com o motivo junto. Quanto menos curtidas de verdade,
     * mais forte: quem acabou de responder "comédia romântica" e marcou dois filmes não pode receber
     * a filmografia inteira do diretor de um deles.
     */
    private List<RecommendationResult> comEmpurrao(List<RecommendationResult> resultados, Preferencias prefs,
                                                   int curtidasReais, Map<Long, String> motivoQuizPorFilme) {
        double combina = curtidasReais == 0 ? 2.0 : curtidasReais < MAX_SEMENTES ? 1.5 : BONUS_GOSTO;
        double naoCombina = curtidasReais == 0 ? 0.4 : curtidasReais < MAX_SEMENTES ? 0.75 : 1.0;
        List<RecommendationResult> ajustados = new ArrayList<>(resultados.size());
        for (RecommendationResult r : resultados) {
            List<String> motivos = tasteMatcher.motivos(prefs, r.getMovie());
            if (motivos.isEmpty()) {
                ajustados.add(new RecommendationResult(r.getMovie(), r.getScore() * naoCombina, r.getReasons(), r.getFactors()));
            } else {
                motivoQuizPorFilme.put(r.getMovie().getId(), motivos.get(0));
                // o motivo do questionário vem primeiro: é o que a pessoa reconhece como dela
                List<String> razoes = new ArrayList<>();
                razoes.add("combina com o que você curte: " + motivos.get(0));
                razoes.addAll(r.getReasons());
                ajustados.add(new RecommendationResult(r.getMovie(), r.getScore() * combina, razoes, r.getFactors()));
            }
        }
        ajustados.sort(Comparator.comparingDouble(RecommendationResult::getScore).reversed());
        return ajustados;
    }

    /**
     * Enquanto o diário é pequeno, pelo menos metade das recomendações combina com as respostas:
     * o que o grafo trouxe e combina vem primeiro, depois os melhores do questionário, e o resto do
     * grafo completa.
     */
    private List<RecommendationResult> garantirGosto(List<RecommendationResult> escolhidos, Preferencias prefs,
                                                     MovieGraph grafo, Set<Long> foraDoResultado) {
        int minimo = TOP_N_USUARIO / 2;
        List<RecommendationResult> combinam = new ArrayList<>();
        List<RecommendationResult> resto = new ArrayList<>();
        for (RecommendationResult r : escolhidos) {
            (tasteMatcher.combina(prefs, r.getMovie()) ? combinam : resto).add(r);
        }
        if (combinam.size() >= minimo) return escolhidos;

        Set<Long> excluir = new HashSet<>(foraDoResultado);
        escolhidos.forEach(r -> excluir.add(r.getMovie().getId()));
        List<RecommendationResult> juntos = new ArrayList<>(combinam);
        juntos.addAll(porGosto(prefs, grafo, excluir, minimo - combinam.size()));
        juntos.addAll(resto);
        // nova passada de variedade: os do questionário podem repetir diretor com os do grafo
        return variados(juntos, foraDoResultado);
    }

    /** os já registrados mais os que ainda não estrearam: o questionário só sugere o que dá para ver */
    private static Set<Long> comNaoLancados(Set<Long> jaRegistrados, MovieGraph grafo) {
        Set<Long> excluir = new HashSet<>(jaRegistrados);
        for (Movie filme : grafo.getAllMovies()) {
            if (!filme.jaEstreou()) excluir.add(filme.getId());
        }
        return excluir;
    }

    /** os filmes que mais combinam com as respostas, com "porque você curte ..." de motivo */
    private List<RecommendationResult> porGosto(Preferencias prefs, MovieGraph grafo, Set<Long> excluir, int quantos) {
        List<Movie> filmes = tasteMatcher.melhores(prefs, grafo.getAllMovies(), excluir, quantos);
        List<RecommendationResult> resultados = new ArrayList<>(filmes.size());
        Deque<String> templates = new ArrayDeque<>();
        Deque<String> aberturas = new ArrayDeque<>();
        for (int i = 0; i < filmes.size(); i++) {
            Movie filme = filmes.get(i);
            List<String> motivosBrutos = tasteMatcher.motivos(prefs, filme);
            List<String> motivos = motivosBrutos.stream()
                    .map(m -> "porque você curte " + m)
                    .toList();
            String explicacao = explainer.explicarQuestionario(motivosBrutos, filme.getId(), i, templates, aberturas);
            // pontuação só para manter a ordem; o front não mostra
            resultados.add(new RecommendationResult(filme, filmes.size() - i, motivos, List.of(), explicacao));
        }
        return resultados;
    }

    public List<RecommendationResultDTO> recomendar(RecommendationRequestDTO request) {
        if (tamanho(request.getLikedMovieIds()) > PREFERENCIAS_MAX || tamanho(request.getFavoriteDirectors()) > PREFERENCIAS_MAX
                || tamanho(request.getFavoriteActors()) > PREFERENCIAS_MAX) {
            throw new ValidacaoException("Envie no máximo " + PREFERENCIAS_MAX + " itens em cada lista");
        }
        List<Long> likedIds = request.getLikedMovieIds() == null ? List.of() : request.getLikedMovieIds();
        Map<Long, MovieFeatures> loaded = likedIds.isEmpty()
                ? Map.of()
                : postgresCandidateSource.loadMovieFeatures(likedIds);
        for (Long id : likedIds) {
            if (!loaded.containsKey(id)) {
                throw new ResourceNotFoundException("Filme não encontrado. Id: " + id);
            }
        }

        LocalDate hoje = LocalDate.now();
        Instant agora = Instant.now();
        List<ReviewSignal> reviews = likedIds.stream()
                .map(id -> new ReviewSignal(id, 4.5, true, false, hoje, agora))
                .toList();
        List<FavoritePersonSignal> pessoas = new ArrayList<>();
        int pos = 1;
        if (request.getFavoriteDirectors() != null) {
            for (String d : request.getFavoriteDirectors()) {
                if (d != null && !d.isBlank()) pessoas.add(new FavoritePersonSignal(false, null, d.trim(), pos++));
            }
        }
        pos = 1;
        if (request.getFavoriteActors() != null) {
            for (String a : request.getFavoriteActors()) {
                if (a != null && !a.isBlank()) pessoas.add(new FavoritePersonSignal(true, null, a.trim(), pos++));
            }
        }

        UserHistoryInput input = new UserHistoryInput(null, reviews, List.of(), pessoas,
                List.of(), List.of(), List.of(), null);
        return calcularHibrido(input, postgresCandidateSource, TOP_N_PADRAO, null).stream()
                .map(RecommendationResultDTO::new)
                .toList();
    }

    private static int tamanho(List<?> lista) {
        return lista == null ? 0 : lista.size();
    }

    private UserPreferences montarPreferencias(RecommendationRequestDTO request, MovieGraph grafo) {
        UserPreferences preferencias = new UserPreferences();

        for (Long id : request.getLikedMovieIds()) {
            Movie filme = grafo.getMovie(id);
            if (filme == null) {
                throw new ResourceNotFoundException("Filme não encontrado. Id: " + id);
            }
            preferencias.addLikedMovie(filme);
        }

        for (String diretor : request.getFavoriteDirectors()) {
            preferencias.addFavoriteDirector(diretor);
        }

        for (String ator : request.getFavoriteActors()) {
            preferencias.addFavoriteActor(ator);
        }

        return preferencias;
    }
}

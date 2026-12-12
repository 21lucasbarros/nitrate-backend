package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.config.SegundoPlano;
import com.lucasbarros.nitrate.dto.DiscoveryItemDTO;
import com.lucasbarros.nitrate.dto.DiscoveryResponseDTO;
import com.lucasbarros.nitrate.dto.RottenTomatoesDTO;
import com.lucasbarros.nitrate.entities.DiscoveryPoolEntry;
import com.lucasbarros.nitrate.entities.Genre;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.repositories.DismissedRecommendationRepository;
import com.lucasbarros.nitrate.repositories.DiscoveryPoolRepository;
import com.lucasbarros.nitrate.repositories.MovieListRepository;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.WatchlistRepository;
import com.lucasbarros.nitrate.tmdb.TmdbClient;
import com.lucasbarros.nitrate.tmdb.TmdbImportService;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCrewMemberDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieSummaryDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPopularResponseDTO;
import com.lucasbarros.nitrate.trakt.TraktClient;
import com.lucasbarros.nitrate.trakt.TraktProperties;
import com.lucasbarros.nitrate.trakt.dto.TraktMovieListItemDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Curadoria da seção "Descubra algo novo": mantém um pool sempre atualizado (~90–110 filmes)
 * combinando tendências da semana (TMDB + Trakt), estreias nos cinemas do Brasil, filmes
 * aclamados pela crítica (Rotten Tomatoes), cinema mundial, joias escondidas e sinais da
 * comunidade Nitrate.
 *
 * Para manter a home instantânea:
 * - Aquece o cache em segundo plano logo que a aplicação sobe;
 * - Na coleta, dispara as listas do TMDB/Trakt em paralelo (virtual threads) e publica a base
 *   curada imediatamente (~500ms em cold start), enriquecendo Rotten Tomatoes e diretores de
 *   forma assíncrona em segundo plano;
 * - Persiste o snapshot em tb_discovery_pool (TTL 6h) para sobreviver a deploys sem cold start.
 */
@Service
public class DiscoveryService {

    private static final Logger log = LoggerFactory.getLogger(DiscoveryService.class);
    private static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");
    private static final Duration VALIDADE_POOL = Duration.ofHours(6);
    private static final int POOL_MAX = 110;
    private static final int ENRIQUECER_RT_MAX = 24;
    private static final int ENRIQUECER_DIRETOR_MAX = 12;
    private static final int CONCORRENCIA_ENRIQUECIMENTO = 6;
    private static final long COMUNIDADE_JANELA_DIAS = 30;
    private static final double NOTA_REJEICAO_GENERO = 2.0;

    @Autowired private DiscoveryPoolRepository poolRepository;
    @Autowired private MovieRepository movieRepository;
    @Autowired private ReviewRepository reviewRepository;
    @Autowired private WatchlistRepository watchlistRepository;
    @Autowired private DismissedRecommendationRepository dismissedRepository;
    @Autowired private MovieListRepository movieListRepository;
    @Autowired private NitrateAccountService nitrateAccountService;
    @Autowired private TmdbClient tmdbClient;
    @Autowired private TraktClient traktClient;
    @Autowired private TraktProperties traktProperties;
    @Autowired private RottenTomatoesService rottenTomatoesService;
    @Autowired private SegundoPlano segundoPlano;
    @Autowired(required = false) private TransactionTemplate transactionTemplate;

    private record PoolEmMemoria(List<DiscoveryPoolEntry> itens, Instant atualizadoEm) {}
    private record BaseColetada(List<DiscoveryPoolEntry> entradas, Map<Long, Boolean> temFranquia, LocalDate hoje, Instant agora) {}

    private volatile PoolEmMemoria cache;
    private final AtomicBoolean atualizando = new AtomicBoolean(false);
    // ReentrantLock e não synchronized: a coleta espera as virtual threads da busca em paralelo, e um
    // synchronized esperando prende a thread do sistema que as rodaria (com 1 vCPU, trava a API toda)
    private final ReentrantLock travaColdStart = new ReentrantLock();

    public record ResultadoAtualizacao(int candidatosNoPool, Instant atualizadoEm) {}

    /**
     * Ao subir o servidor, já carrega o snapshot do banco para memória (e agenda o refresh se
     * estiver vazio ou vencido), evitando que o primeiro visitante pague qualquer cold start.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void aquecerNoInicio() {
        segundoPlano.enviar(() -> {
            try {
                carregarDoBancoSeNecessario();
                PoolEmMemoria atual = cache;
                if (atual == null || atual.itens().isEmpty()
                        || atual.atualizadoEm().plus(VALIDADE_POOL).isBefore(Instant.now())) {
                    atualizarPool();
                }
            } catch (Exception e) {
                log.warn("Descoberta: falha no aquecimento inicial: {}", e.getMessage());
            }
        }, "aquecer-pool-descoberta");
    }

    /**
     * Devolve a vitrine personalizada da seção "Descubra algo novo".
     * Sem @Transactional para não segurar conexão do banco se precisar aquecer o pool no TMDB.
     */
    public DiscoveryResponseDTO descobrir(User user, String tab, int seed, Collection<Long> excluirIdsLocais) {
        PoolEmMemoria pool = obterPool();
        if (pool.itens().isEmpty()) {
            return new DiscoveryResponseDTO(null, List.of(), DiscoveryCurator.normalizarTab(tab), 0, pool.atualizadoEm());
        }

        List<Long> tmdbIdsDoPool = pool.itens().stream().map(DiscoveryPoolEntry::getTmdbId).toList();
        Map<Long, Movie> locaisPorTmdb = new HashMap<>();
        Map<Long, String> franquiaPorTmdb = new HashMap<>();
        for (Movie m : movieRepository.findByTmdbIdIn(tmdbIdsDoPool)) {
            locaisPorTmdb.put(m.getTmdbId(), m);
            if (m.getFranchise() != null) {
                franquiaPorTmdb.put(m.getTmdbId(), m.getFranchise().getName());
            }
        }

        Set<Long> tmdbExcluidos = new HashSet<>();
        Set<String> generosRejeitados = new HashSet<>();

        if (excluirIdsLocais != null && !excluirIdsLocais.isEmpty()) {
            for (Movie m : movieRepository.findAllById(excluirIdsLocais)) {
                if (m.getTmdbId() != null) tmdbExcluidos.add(m.getTmdbId());
            }
        }

        if (user != null) {
            carregarContextoUsuario(user, tmdbExcluidos, generosRejeitados);
        }

        LocalDate hoje = LocalDate.now(FUSO);
        String aba = DiscoveryCurator.normalizarTab(tab);
        DiscoveryCurator.Selecao selecao = DiscoveryCurator.selecionar(
                pool.itens(), aba, tmdbExcluidos, generosRejeitados, franquiaPorTmdb,
                hoje, user == null ? null : user.getId(), seed);

        DiscoveryItemDTO destaque = selecao.destaque() == null
                ? null
                : paraDto(selecao.destaque(), locaisPorTmdb.get(selecao.destaque().getTmdbId()), hoje);
        List<DiscoveryItemDTO> itens = selecao.itens().stream()
                .map(entry -> paraDto(entry, locaisPorTmdb.get(entry.getTmdbId()), hoje))
                .toList();

        return new DiscoveryResponseDTO(destaque, itens, aba, selecao.totalElegiveis(), pool.atualizadoEm());
    }

    /** atualização completa (base rápida + enriquecimento de crítica e diretores), usada pelo cron e pelo startup */
    public ResultadoAtualizacao atualizarPool() {
        BaseColetada base = coletarBaseRapida();
        if (base.entradas().isEmpty()) {
            return new ResultadoAtualizacao(0, base.agora());
        }
        // já publica a base rápida na memória imediatamente para liberar leituras enquanto enriquece
        cache = new PoolEmMemoria(List.copyOf(base.entradas()), base.agora());

        List<DiscoveryPoolEntry> enriquecidos = enriquecerEmParalelo(base);
        salvarSnapshot(enriquecidos);
        cache = new PoolEmMemoria(List.copyOf(enriquecidos), base.agora());
        log.info("Descoberta: pool atualizado com {} filmes curados.", enriquecidos.size());
        return new ResultadoAtualizacao(enriquecidos.size(), base.agora());
    }

    private PoolEmMemoria obterPool() {
        carregarDoBancoSeNecessario();
        PoolEmMemoria atual = cache;
        Instant agora = Instant.now();

        if (atual == null || atual.itens().isEmpty()) {
            // cold start absoluto: roda só a fase rápida (~500ms em paralelo) e enriquece RT/diretores depois
            travaColdStart.lock();
            try {
                atual = cache;
                if (atual == null || atual.itens().isEmpty()) {
                    BaseColetada base = coletarBaseRapida();
                    if (!base.entradas().isEmpty()) {
                        salvarSnapshot(base.entradas());
                        atual = new PoolEmMemoria(List.copyOf(base.entradas()), base.agora());
                        cache = atual;
                        agendarEnriquecimento(base);
                    }
                }
            } finally {
                travaColdStart.unlock();
            }
            return atual != null ? atual : new PoolEmMemoria(List.of(), agora);
        }

        // snapshot vencido (> 6h): devolve o atual na hora e atualiza em segundo plano
        if (atual.atualizadoEm().plus(VALIDADE_POOL).isBefore(agora)) {
            agendarAtualizacaoEmSegundoPlano();
        }
        return atual;
    }

    private void carregarDoBancoSeNecessario() {
        if (cache != null) return;
        List<DiscoveryPoolEntry> doBanco = poolRepository.findAllByOrderByDiscoveryScoreDesc();
        if (!doBanco.isEmpty()) {
            Instant em = doBanco.stream()
                    .map(DiscoveryPoolEntry::getUpdatedAt)
                    .max(Comparator.naturalOrder())
                    .orElse(Instant.EPOCH);
            cache = new PoolEmMemoria(List.copyOf(doBanco), em);
        }
    }

    private void agendarAtualizacaoEmSegundoPlano() {
        if (!atualizando.compareAndSet(false, true)) return;
        boolean enfileirado = segundoPlano.enviar(() -> {
            try {
                atualizarPool();
            } catch (Exception e) {
                log.warn("Descoberta: falha ao atualizar o pool em segundo plano: {}", e.getMessage());
            } finally {
                atualizando.set(false);
            }
        }, "atualizar-pool-descoberta");
        if (!enfileirado) atualizando.set(false);
    }

    private void agendarEnriquecimento(BaseColetada base) {
        if (!atualizando.compareAndSet(false, true)) return;
        boolean enfileirado = segundoPlano.enviar(() -> {
            try {
                List<DiscoveryPoolEntry> enriquecidos = enriquecerEmParalelo(base);
                if (!enriquecidos.isEmpty()) {
                    salvarSnapshot(enriquecidos);
                    cache = new PoolEmMemoria(List.copyOf(enriquecidos), Instant.now());
                    log.info("Descoberta: enriquecimento de crítica e direção concluído ({} filmes).", enriquecidos.size());
                }
            } catch (Exception e) {
                log.warn("Descoberta: falha no enriquecimento em segundo plano: {}", e.getMessage());
            } finally {
                atualizando.set(false);
            }
        }, "enriquecer-pool-descoberta");
        if (!enfileirado) atualizando.set(false);
    }

    private void carregarContextoUsuario(User user, Set<Long> tmdbExcluidos, Set<String> generosRejeitados) {
        for (Object[] linha : reviewRepository.findRegistrosParaDescoberta(user)) {
            if (linha[1] != null) tmdbExcluidos.add((Long) linha[1]);
        }
        for (Object[] linha : watchlistRepository.findIdsParaDescoberta(user)) {
            if (linha[1] != null) tmdbExcluidos.add((Long) linha[1]);
        }
        for (Object[] linha : dismissedRepository.findIdsParaDescoberta(user)) {
            if (linha[1] != null) tmdbExcluidos.add((Long) linha[1]);
        }
        generosRejeitados.addAll(reviewRepository.findGenerosRejeitados(user, NOTA_REJEICAO_GENERO, 3));
    }

    private record LoteTmdb(TmdbPopularResponseDTO resposta, Consumer<DiscoveryPoolEntry> marcador) {}

    /**
     * Fase 1 (rápida): dispara todas as consultas de lista ao TMDB e Trakt em paralelo com virtual threads,
     * cruza com o banco local e devolve o pool ranqueado pronto para exibição imediata.
     */
    private BaseColetada coletarBaseRapida() {
        LocalDate hoje = LocalDate.now(FUSO);
        Instant agora = Instant.now();

        String ateHoje = hoje.toString();
        String de18Meses = hoje.minusMonths(18).toString();
        String de4Anos = hoje.minusYears(4).toString();
        String de15Anos = hoje.minusYears(15).toString();
        String ate2Anos = hoje.minusYears(2).toString();

        List<LoteTmdb> lotesTmdb;
        Set<Long> traktEmAlta;

        try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
            List<CompletableFuture<LoteTmdb>> futurosTmdb = List.of(
                    buscarLoteAsync(exec, () -> tmdbClient.filmesEmAltaSemana(1), e -> e.setTrendingTmdb(true)),
                    buscarLoteAsync(exec, () -> tmdbClient.filmesEmAltaSemana(2), e -> e.setTrendingTmdb(true)),
                    buscarLoteAsync(exec, () -> tmdbClient.filmesEmCartazBrasil(1), e -> e.setInTheatersBr(true)),
                    buscarLoteAsync(exec, () -> tmdbClient.descobrirFilmes(new TmdbClient.DiscoverParams(
                            "vote_average.desc", de18Meses, ateHoje, 7.2, 150, null, null, "10770", 1)), e -> {}),
                    buscarLoteAsync(exec, () -> tmdbClient.descobrirFilmes(new TmdbClient.DiscoverParams(
                            "popularity.desc", de18Meses, ateHoje, 7.0, 120, null, null, "10770", 1)), e -> {}),
                    buscarLoteAsync(exec, () -> tmdbClient.descobrirFilmes(new TmdbClient.DiscoverParams(
                            "popularity.desc", de4Anos, ateHoje, 7.2, 80, null, "en", "10770", 1)), e -> {}),
                    buscarLoteAsync(exec, () -> tmdbClient.descobrirFilmes(new TmdbClient.DiscoverParams(
                            "vote_average.desc", de4Anos, ateHoje, 7.4, 100, null, "en", "10770", 1)), e -> {}),
                    buscarLoteAsync(exec, () -> tmdbClient.descobrirFilmes(new TmdbClient.DiscoverParams(
                            "vote_average.desc", de15Anos, ate2Anos, 7.6, 220, 4500, null, "10770", 1)), e -> {}),
                    buscarLoteAsync(exec, () -> tmdbClient.descobrirFilmes(new TmdbClient.DiscoverParams(
                            "popularity.desc", de15Anos, ate2Anos, 7.5, 200, 4500, null, "10770", 1)), e -> {})
            );
            CompletableFuture<Set<Long>> futuroTrakt = CompletableFuture.supplyAsync(this::coletarTrakt, exec);

            lotesTmdb = futurosTmdb.stream().map(CompletableFuture::join).toList();
            traktEmAlta = futuroTrakt.join();
        }

        Map<Long, DiscoveryPoolEntry> porTmdbId = new LinkedHashMap<>();
        for (LoteTmdb lote : lotesTmdb) {
            mesclarLote(lote.resposta(), porTmdbId, lote.marcador());
        }
        for (Long tmdbId : traktEmAlta) {
            DiscoveryPoolEntry existente = porTmdbId.get(tmdbId);
            if (existente != null) existente.setTrendingTrakt(true);
        }

        if (porTmdbId.isEmpty()) {
            return new BaseColetada(fallbackLocal(hoje, agora), Map.of(), hoje, agora);
        }

        Map<Long, Integer> registrosRecentes = coletarAtividadeComunidade();
        Set<Long> listasOficiais = coletarListasOficiais();

        List<Long> todosTmdbIds = new ArrayList<>(porTmdbId.keySet());
        Map<Long, Movie> locais = new HashMap<>();
        for (Movie m : movieRepository.findByTmdbIdIn(todosTmdbIds)) {
            locais.put(m.getTmdbId(), m);
        }
        Map<Long, Double> mediasNitrate = new HashMap<>();
        for (Object[] linha : reviewRepository.findMediasPorTmdbId(todosTmdbIds)) {
            Long tmdbId = (Long) linha[0];
            Double media = (Double) linha[1];
            long pessoas = ((Number) linha[2]).longValue();
            if (tmdbId != null && media != null && pessoas >= 2) {
                mediasNitrate.put(tmdbId, Math.round(media * 10.0) / 10.0);
            }
        }

        Map<Long, Boolean> temFranquia = new HashMap<>();
        for (DiscoveryPoolEntry e : porTmdbId.values()) {
            Movie local = locais.get(e.getTmdbId());
            if (local != null) {
                if (local.getDirector() != null) e.setDirector(local.getDirector().getName());
                if (local.getFranchise() != null) temFranquia.put(e.getTmdbId(), true);
                if (local.getReleaseDate() != null) e.setReleaseDate(local.getReleaseDate());
            }
            e.setNitrateRating(mediasNitrate.get(e.getTmdbId()));
            e.setNitrateRecentCount(registrosRecentes.getOrDefault(e.getTmdbId(), 0));
            e.setInOfficialList(listasOficiais.contains(e.getTmdbId()));
        }

        List<DiscoveryPoolEntry> ordenados = new ArrayList<>();
        for (DiscoveryPoolEntry e : porTmdbId.values()) {
            if (!DiscoveryCurator.elegivel(e, hoje)) continue;
            e.setDiscoveryScore(DiscoveryCurator.calcularScore(e, hoje, Boolean.TRUE.equals(temFranquia.get(e.getTmdbId()))));
            e.setCategory(DiscoveryCurator.classificarCategoria(e, hoje));
            e.setReason(DiscoveryCurator.gerarMotivo(e, hoje));
            e.setUpdatedAt(agora);
            ordenados.add(e);
        }
        ordenados.sort(Comparator.comparingDouble(DiscoveryPoolEntry::getDiscoveryScore).reversed());
        if (ordenados.size() > POOL_MAX) {
            ordenados = new ArrayList<>(ordenados.subList(0, POOL_MAX));
        }
        return new BaseColetada(ordenados, temFranquia, hoje, agora);
    }

    /**
     * Fase 2 (enriquecimento paralelo controlado): busca notas do Rotten Tomatoes e diretores dos
     * principais candidatos sem bloquear a exibição inicial da home.
     */
    private List<DiscoveryPoolEntry> enriquecerEmParalelo(BaseColetada base) {
        List<DiscoveryPoolEntry> candidatos = base.entradas();
        Semaphore limite = new Semaphore(CONCORRENCIA_ENRIQUECIMENTO);

        try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
            List<CompletableFuture<Void>> tarefas = new ArrayList<>();
            int rtCont = 0;
            int dirCont = 0;
            for (DiscoveryPoolEntry e : candidatos) {
                boolean buscarRt = traktProperties.configurado() && rtCont < ENRIQUECER_RT_MAX;
                boolean buscarDir = (e.getDirector() == null || e.getDirector().isBlank()) && dirCont < ENRIQUECER_DIRETOR_MAX;
                if (buscarRt) rtCont++;
                if (buscarDir) dirCont++;
                if (!buscarRt && !buscarDir) continue;

                final boolean doRt = buscarRt;
                final boolean doDir = buscarDir;
                tarefas.add(CompletableFuture.runAsync(() -> {
                    try {
                        limite.acquire();
                        try {
                            if (doRt) {
                                RottenTomatoesDTO rt = rottenTomatoesService.doFilmePorTmdbId(e.getTmdbId());
                                if (rt != null && (rt.critics() != null || rt.audience() != null)) {
                                    e.setRtCritics(rt.critics());
                                    e.setRtCriticsState(rt.criticsState());
                                    e.setRtAudience(rt.audience());
                                    e.setRtAudienceState(rt.audienceState());
                                    e.setRtUrl(rt.url());
                                }
                            }
                            if (doDir) {
                                preencherDiretorDoTmdb(e);
                            }
                        } finally {
                            limite.release();
                        }
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                }, exec));
            }
            tarefas.forEach(CompletableFuture::join);
        }

        Instant agora = Instant.now();
        List<DiscoveryPoolEntry> finalistas = new ArrayList<>(candidatos.size());
        for (DiscoveryPoolEntry e : candidatos) {
            if (!DiscoveryCurator.elegivel(e, base.hoje())) continue;
            e.setDiscoveryScore(DiscoveryCurator.calcularScore(
                    e, base.hoje(), Boolean.TRUE.equals(base.temFranquia().get(e.getTmdbId()))));
            e.setCategory(DiscoveryCurator.classificarCategoria(e, base.hoje()));
            e.setReason(DiscoveryCurator.gerarMotivo(e, base.hoje()));
            e.setUpdatedAt(agora);
            finalistas.add(e);
        }
        finalistas.sort(Comparator.comparingDouble(DiscoveryPoolEntry::getDiscoveryScore).reversed());
        return finalistas;
    }

    private CompletableFuture<LoteTmdb> buscarLoteAsync(ExecutorService exec,
                                                        Supplier<TmdbPopularResponseDTO> chamada,
                                                        Consumer<DiscoveryPoolEntry> marcador) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return new LoteTmdb(chamada.get(), marcador);
            } catch (RuntimeException e) {
                log.warn("Descoberta: falha em consulta ao TMDB: {}", e.getMessage());
                return new LoteTmdb(null, marcador);
            }
        }, exec);
    }

    private void mesclarLote(TmdbPopularResponseDTO resposta,
                             Map<Long, DiscoveryPoolEntry> destino,
                             Consumer<DiscoveryPoolEntry> marcar) {
        if (resposta == null || resposta.getResults() == null) return;
        for (TmdbMovieSummaryDTO resumo : resposta.getResults()) {
            if (resumo.getId() == null || resumo.isAdult()) continue;
            DiscoveryPoolEntry entry = destino.computeIfAbsent(resumo.getId(), id -> criarDeResumo(resumo));
            if ((entry.getBackdropPath() == null || entry.getBackdropPath().isBlank()) && resumo.getBackdropPath() != null) {
                entry.setBackdropPath(resumo.getBackdropPath());
            }
            if ((entry.getOverview() == null || entry.getOverview().isBlank()) && resumo.getOverview() != null) {
                entry.setOverview(truncar(resumo.getOverview(), 1000));
            }
            marcar.accept(entry);
        }
    }

    private DiscoveryPoolEntry criarDeResumo(TmdbMovieSummaryDTO resumo) {
        DiscoveryPoolEntry e = new DiscoveryPoolEntry();
        e.setTmdbId(resumo.getId());
        e.setTitle(truncar(resumo.getTitle(), 255));
        LocalDate data = TmdbImportService.extrairData(resumo.getReleaseDate());
        e.setReleaseDate(data);
        e.setReleaseYear(data != null ? data.getYear() : extrairAno(resumo.getReleaseDate()));
        e.setPosterPath(resumo.getPosterPath());
        e.setBackdropPath(resumo.getBackdropPath());
        e.setOverview(truncar(resumo.getOverview(), 1000));
        e.setOriginalLanguage(resumo.getOriginalLanguage());
        e.setGenreList(DiscoveryCurator.nomesDeGeneros(resumo.getGenreIds()));
        e.setTmdbRating(resumo.getVoteAverage());
        e.setVoteCount(resumo.getVoteCount());
        e.setPopularity(resumo.getPopularity() == null ? 0.0 : resumo.getPopularity());
        return e;
    }

    private Set<Long> coletarTrakt() {
        if (!traktProperties.configurado()) return Set.of();
        Set<Long> ids = new HashSet<>();
        try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
            CompletableFuture<List<TraktMovieListItemDTO>> trending = CompletableFuture.supplyAsync(() -> {
                try {
                    return traktClient.buscarFilmesEmAlta(30);
                } catch (RuntimeException e) {
                    log.warn("Descoberta: falha ao buscar trending na Trakt: {}", e.getMessage());
                    return List.of();
                }
            }, exec);
            CompletableFuture<List<TraktMovieListItemDTO>> weekly = CompletableFuture.supplyAsync(() -> {
                try {
                    return traktClient.buscarFilmesMaisAssistidosSemana(30);
                } catch (RuntimeException e) {
                    log.warn("Descoberta: falha ao buscar watched/weekly na Trakt: {}", e.getMessage());
                    return List.of();
                }
            }, exec);
            for (TraktMovieListItemDTO item : trending.join()) {
                if (item.tmdbId() != null) ids.add(item.tmdbId());
            }
            for (TraktMovieListItemDTO item : weekly.join()) {
                if (item.tmdbId() != null) ids.add(item.tmdbId());
            }
        }
        return ids;
    }

    private Map<Long, Integer> coletarAtividadeComunidade() {
        Map<Long, Integer> porTmdb = new HashMap<>();
        try {
            List<Object[]> linhas = reviewRepository.findMaisRegistrados(
                    Instant.now().minus(Duration.ofDays(COMUNIDADE_JANELA_DIAS)), PageRequest.of(0, 40));
            List<Long> movieIds = linhas.stream().map(l -> ((Number) l[0]).longValue()).toList();
            Map<Long, Long> tmdbPorMovieId = new HashMap<>();
            for (Movie m : movieRepository.findAllById(movieIds)) {
                if (m.getTmdbId() != null) tmdbPorMovieId.put(m.getId(), m.getTmdbId());
            }
            for (Object[] linha : linhas) {
                Long movieId = ((Number) linha[0]).longValue();
                int pessoas = ((Number) linha[1]).intValue();
                Long tmdbId = tmdbPorMovieId.get(movieId);
                if (tmdbId != null) porTmdb.put(tmdbId, pessoas);
            }
        } catch (RuntimeException e) {
            log.warn("Descoberta: falha ao ler atividade recente da comunidade: {}", e.getMessage());
        }
        return porTmdb;
    }

    private Set<Long> coletarListasOficiais() {
        try {
            return nitrateAccountService.existente()
                    .map(conta -> new HashSet<>(movieListRepository.findTmdbIdsEmListasPublicas(conta)))
                    .orElseGet(HashSet::new);
        } catch (RuntimeException e) {
            log.warn("Descoberta: falha ao ler listas oficiais: {}", e.getMessage());
            return Set.of();
        }
    }

    private void preencherDiretorDoTmdb(DiscoveryPoolEntry e) {
        try {
            TmdbMovieDetailDTO detalhe = tmdbClient.buscarDetalhesComCreditos(e.getTmdbId());
            if (detalhe == null || detalhe.getCredits() == null) return;
            for (TmdbCrewMemberDTO membro : detalhe.getCredits().getCrew()) {
                if ("Director".equals(membro.getJob()) && membro.getName() != null && !membro.getName().isBlank()) {
                    e.setDirector(truncar(membro.getName(), 255));
                    break;
                }
            }
            if ((e.getOverview() == null || e.getOverview().isBlank()) && detalhe.getOverview() != null) {
                e.setOverview(truncar(detalhe.getOverview(), 1000));
            }
        } catch (RuntimeException ex) {
            log.debug("Descoberta: sem detalhes de diretor para {}: {}", e.getTmdbId(), ex.getMessage());
        }
    }

    private List<DiscoveryPoolEntry> fallbackLocal(LocalDate hoje, Instant agora) {
        Supplier<List<DiscoveryPoolEntry>> montar = () -> {
            List<DiscoveryPoolEntry> fallback = new ArrayList<>();
            for (Movie m : movieRepository.findAll(PageRequest.of(0, 60)).getContent()) {
                if (m.getTmdbId() == null || m.getPosterPath() == null || !m.jaEstreou(hoje)) continue;
                if (m.getRating() == null || m.getRating() < 6.8) continue;
                DiscoveryPoolEntry e = new DiscoveryPoolEntry();
                e.setTmdbId(m.getTmdbId());
                e.setTitle(truncar(m.getTitle(), 255));
                e.setReleaseYear(m.getReleaseYear());
                e.setReleaseDate(m.getReleaseDate());
                e.setPosterPath(m.getPosterPath());
                e.setOverview(truncar(m.getOverview(), 1000));
                e.setDirector(m.getDirector() != null ? m.getDirector().getName() : null);
                e.setGenreList(m.getGenres().stream().map(Genre::getName).toList());
                e.setTmdbRating(m.getRating());
                e.setVoteCount(500);
                e.setPopularity(20.0);
                e.setCategory(DiscoveryCurator.TAB_ACCLAIMED);
                e.setReason("Bem avaliado");
                e.setDiscoveryScore(m.getRating() / 10.0);
                e.setUpdatedAt(agora);
                fallback.add(e);
            }
            return fallback;
        };
        return transactionTemplate != null ? transactionTemplate.execute(s -> montar.get()) : montar.get();
    }

    private void salvarSnapshot(List<DiscoveryPoolEntry> novoPool) {
        Runnable gravar = () -> {
            poolRepository.deleteAllInBatch();
            poolRepository.saveAll(novoPool);
        };
        if (transactionTemplate != null) {
            transactionTemplate.executeWithoutResult(status -> gravar.run());
        } else {
            gravar.run();
        }
    }

    private DiscoveryItemDTO paraDto(DiscoveryPoolEntry e, Movie local, LocalDate hoje) {
        RottenTomatoesDTO rt = (e.getRtCritics() != null || e.getRtAudience() != null)
                ? new RottenTomatoesDTO(e.getRtCritics(), e.getRtCriticsState(), e.getRtAudience(), e.getRtAudienceState(), e.getRtUrl())
                : null;
        return new DiscoveryItemDTO(
                local == null ? null : local.getId(),
                local == null ? null : local.getSlug(),
                e.getTmdbId(),
                e.getTitle(),
                e.getReleaseYear(),
                e.getReleaseDate(),
                e.getPosterPath(),
                e.getBackdropPath(),
                e.getOverview(),
                e.getDirector() != null ? e.getDirector() : (local != null && local.getDirector() != null ? local.getDirector().getName() : null),
                e.getOriginalLanguage(),
                DiscoveryCurator.rotuloDeOrigem(e.getOriginalLanguage()),
                e.genreList(),
                e.getTmdbRating() == null ? null : Math.round(e.getTmdbRating() * 10.0) / 10.0,
                rt,
                e.getNitrateRating(),
                e.getCategory(),
                DiscoveryCurator.gerarSelo(e, hoje),
                e.getReason()
        );
    }

    private static Integer extrairAno(String releaseDate) {
        if (releaseDate == null || releaseDate.length() < 4) return null;
        try {
            return Integer.parseInt(releaseDate.substring(0, 4));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String truncar(String texto, int max) {
        if (texto == null) return null;
        return texto.length() <= max ? texto : texto.substring(0, max);
    }
}

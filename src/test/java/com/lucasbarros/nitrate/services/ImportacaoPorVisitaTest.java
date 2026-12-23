package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.Series;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.SeriesRepository;
import com.lucasbarros.nitrate.security.CustomUserDetails;
import com.lucasbarros.nitrate.security.RateLimiter;
import com.lucasbarros.nitrate.services.exceptions.ImportacaoLimitadaException;
import com.lucasbarros.nitrate.services.exceptions.OrcamentoTmdbEsgotadoException;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import com.lucasbarros.nitrate.services.exceptions.ServicoIndisponivelException;
import com.lucasbarros.nitrate.tmdb.TmdbClient;
import com.lucasbarros.nitrate.tmdb.TmdbImportService;
import com.lucasbarros.nitrate.tmdb.dto.TmdbTvDetailDTO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

// abrir um filme ou série do TMDB (GET /movies/tmdb/{id} e /series/tmdb/{id}): quem importa,
// com qual limite, e o que nunca gasta o limite (sem banco: repositórios e TMDB simulados)
@ExtendWith(MockitoExtension.class)
class ImportacaoPorVisitaTest {

    @Mock private MovieRepository movieRepository;
    @Mock private SeriesRepository seriesRepository;
    @Mock private TmdbImportService tmdbImportService;
    @Mock private TmdbClient tmdbClient;
    @InjectMocks private MovieService movieService;
    @InjectMocks private SeriesService seriesService;

    private final OrcamentoImportacaoAnonimaTest.RelogioManual relogio = new OrcamentoImportacaoAnonimaTest.RelogioManual();
    private OrcamentoImportacaoAnonima orcamento;
    private RateLimiter rateLimiter;

    // o "banco": tmdbId -> filme/série já importados
    private final Map<Long, Movie> filmes = new ConcurrentHashMap<>();
    private final Map<Long, Series> series = new ConcurrentHashMap<>();
    private final AtomicInteger proximoId = new AtomicInteger(100);

    @BeforeEach
    void configura() {
        orcamento = new OrcamentoImportacaoAnonima(60, relogio);
        rateLimiter = new RateLimiter();
        LimiteImportacaoVisita limite = new LimiteImportacaoVisita();
        ReflectionTestUtils.setField(limite, "orcamentoAnonimo", orcamento);
        ReflectionTestUtils.setField(limite, "rateLimiter", rateLimiter);
        ReflectionTestUtils.setField(movieService, "limiteImportacaoVisita", limite);
        ReflectionTestUtils.setField(seriesService, "limiteImportacaoVisita", limite);

        lenient().when(movieRepository.findByTmdbId(anyLong()))
                .thenAnswer(inv -> Optional.ofNullable(filmes.get(inv.<Long>getArgument(0))));
        lenient().when(tmdbImportService.obterOuImportar(anyLong())).thenAnswer(inv -> {
            Long tmdbId = inv.getArgument(0);
            return filmes.computeIfAbsent(tmdbId, this::filme);
        });
        lenient().when(seriesRepository.findByTmdbId(anyLong()))
                .thenAnswer(inv -> Optional.ofNullable(series.get(inv.<Long>getArgument(0))));
        lenient().when(seriesRepository.save(any(Series.class))).thenAnswer(inv -> {
            Series s = inv.getArgument(0);
            s.setId((long) proximoId.incrementAndGet());
            series.put(s.getTmdbId(), s);
            return s;
        });
        lenient().when(tmdbClient.buscarSerie(anyLong())).thenAnswer(inv -> detalheSerie(inv.getArgument(0)));
    }

    @AfterEach
    void sair() {
        SecurityContextHolder.clearContext();
    }

    private Movie filme(Long tmdbId) {
        Movie m = new Movie();
        m.setId((long) proximoId.incrementAndGet());
        m.setTmdbId(tmdbId);
        return m;
    }

    private static TmdbTvDetailDTO detalheSerie(Long tmdbId) {
        TmdbTvDetailDTO d = new TmdbTvDetailDTO();
        d.setId(tmdbId);
        d.setName("Série " + tmdbId);
        return d;
    }

    private static void logadoComo(long id) {
        User u = new User();
        u.setId(id);
        u.setUsername("u" + id);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new CustomUserDetails(u), null, List.of()));
    }

    private void esgotarOrcamentoAnonimo() {
        while (orcamento.reservar().isPresent()) { }
    }

    // ---- títulos que já estão no catálogo

    @Test
    void filmeQueJaExisteNaoGastaNadaMesmoComOrcamentoEsgotado() {
        filmes.put(603L, filme(603L));
        esgotarOrcamentoAnonimo();

        assertEquals(filmes.get(603L).getId(), movieService.obterOuImportarIdParaVisita(603L));
        verify(tmdbImportService, never()).obterOuImportar(anyLong());
    }

    @Test
    void serieQueJaExisteNaoGastaNada() {
        Series s = new Series();
        s.setId(5L);
        s.setTmdbId(1396L);
        series.put(1396L, s);

        assertEquals(5L, seriesService.obterOuImportarIdParaVisita(1396L));
        assertEquals(0, orcamento.usadas());
        verify(tmdbClient, never()).buscarSerie(anyLong());
    }

    @Test
    void filmeQueJaExisteParaQuemEstaLogadoNaoGastaOLimiteDaConta() {
        logadoComo(1);
        filmes.put(603L, filme(603L));
        for (int i = 0; i < 30; i++) movieService.obterOuImportarIdParaVisita(603L);
        assertEquals(true, rateLimiter.tentar("u-importacao-tmdb:1", LimiteImportacaoVisita.POR_MINUTO, Duration.ofMinutes(1)));
    }

    // ---- visitantes sem login

    @Test
    void filmeNovoSemLoginImportaEGastaUmaVaga() {
        Long id = movieService.obterOuImportarIdParaVisita(10L);

        assertEquals(filmes.get(10L).getId(), id);
        assertEquals(1, orcamento.usadas());
        verify(tmdbImportService, times(1)).obterOuImportar(10L);
    }

    @Test
    void semLoginAcimaDoOrcamentoDa429SemTmdbNemGravacao() {
        esgotarOrcamentoAnonimo();

        assertThrows(ImportacaoLimitadaException.class, () -> movieService.obterOuImportarIdParaVisita(10L));
        assertThrows(ImportacaoLimitadaException.class, () -> seriesService.obterOuImportarIdParaVisita(20L));
        verify(tmdbImportService, never()).obterOuImportar(anyLong());
        verify(tmdbClient, never()).buscarSerie(anyLong());
        verify(movieRepository, never()).save(any());
        verify(seriesRepository, never()).save(any());
    }

    @Test
    void filmesESeriesSemLoginDividemOMesmoOrcamento() {
        for (long i = 1; i <= 30; i++) movieService.obterOuImportarIdParaVisita(i);
        for (long i = 1; i <= 30; i++) seriesService.obterOuImportarIdParaVisita(i);
        assertThrows(ImportacaoLimitadaException.class, () -> movieService.obterOuImportarIdParaVisita(99L));
        assertThrows(ImportacaoLimitadaException.class, () -> seriesService.obterOuImportarIdParaVisita(99L));
    }

    // ---- contas logadas

    @Test
    void logadoUsaOLimiteDaContaENaoOOrcamentoSemLogin() {
        esgotarOrcamentoAnonimo();
        logadoComo(1);

        Long id = movieService.obterOuImportarIdParaVisita(10L);

        assertEquals(filmes.get(10L).getId(), id);
        assertEquals(60, orcamento.usadas());
    }

    @Test
    void logadoPassaDoLimitePorMinutoSomandoFilmesESeries() {
        logadoComo(1);
        for (long i = 1; i <= 10; i++) movieService.obterOuImportarIdParaVisita(i);
        for (long i = 1; i <= 10; i++) seriesService.obterOuImportarIdParaVisita(i);

        assertThrows(ImportacaoLimitadaException.class, () -> movieService.obterOuImportarIdParaVisita(50L));
        assertThrows(ImportacaoLimitadaException.class, () -> seriesService.obterOuImportarIdParaVisita(50L));
        verify(tmdbImportService, never()).obterOuImportar(50L);
        verify(tmdbClient, never()).buscarSerie(50L);

        // outra conta tem o próprio limite
        logadoComo(2);
        movieService.obterOuImportarIdParaVisita(50L);
        assertEquals(0, orcamento.usadas());
    }

    @Test
    void logadoPassaDoLimitePorDia() {
        logadoComo(1);
        for (int i = 0; i < LimiteImportacaoVisita.POR_DIA; i++) {
            rateLimiter.tentar("u-importacao-tmdb-dia:1", LimiteImportacaoVisita.POR_DIA, Duration.ofDays(1));
        }
        assertThrows(ImportacaoLimitadaException.class, () -> movieService.obterOuImportarIdParaVisita(10L));
        verify(tmdbImportService, never()).obterOuImportar(anyLong());
    }

    // ---- concorrência

    @Test
    void visitasSimultaneasAoMesmoFilmeNovoImportamUmaVezEGastamUmaVaga() throws Exception {
        doAnswer(inv -> {
            Thread.sleep(100); // as outras chegam e esperam a trava do filme
            return filmes.computeIfAbsent(10L, this::filme);
        }).when(tmdbImportService).obterOuImportar(10L);

        ExecutorService threads = Executors.newFixedThreadPool(8);
        CountDownLatch largada = new CountDownLatch(1);
        List<Future<Long>> resultados = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            resultados.add(threads.submit(() -> {
                largada.await();
                return movieService.obterOuImportarIdParaVisita(10L);
            }));
        }
        largada.countDown();
        Long id = null;
        for (Future<Long> r : resultados) {
            Long obtido = r.get(10, TimeUnit.SECONDS);
            if (id == null) id = obtido;
            assertEquals(id, obtido);
        }
        threads.shutdown();

        verify(tmdbImportService, times(1)).obterOuImportar(10L);
        assertEquals(1, orcamento.usadas());
    }

    @Test
    void visitasSimultaneasAMesmaSerieNovaImportamUmaVez() throws Exception {
        doAnswer(inv -> {
            Thread.sleep(100);
            return detalheSerie(20L);
        }).when(tmdbClient).buscarSerie(20L);
        ExecutorService threads = Executors.newFixedThreadPool(6);
        CountDownLatch largada = new CountDownLatch(1);
        List<Future<Long>> resultados = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            resultados.add(threads.submit(() -> {
                largada.await();
                return seriesService.obterOuImportarIdParaVisita(20L);
            }));
        }
        largada.countDown();
        List<Long> ids = new ArrayList<>();
        for (Future<Long> r : resultados) ids.add(r.get(10, TimeUnit.SECONDS));
        threads.shutdown();
        for (Long id : ids) assertEquals(series.get(20L).getId(), id);

        verify(seriesRepository, times(1)).save(any(Series.class));
        assertEquals(1, orcamento.usadas());
    }

    // ---- o que devolve (ou não) a vaga

    @Test
    void tmdbOrcamentoRecusandoAntesDaChamadaDevolveAVaga() {
        doThrow(new OrcamentoTmdbEsgotadoException("cheio")).when(tmdbImportService).obterOuImportar(10L);
        doThrow(new OrcamentoTmdbEsgotadoException("cheio")).when(tmdbClient).buscarSerie(20L);

        assertThrows(ServicoIndisponivelException.class, () -> movieService.obterOuImportarIdParaVisita(10L));
        assertThrows(ServicoIndisponivelException.class, () -> seriesService.obterOuImportarIdParaVisita(20L));
        assertEquals(0, orcamento.usadas());
    }

    @Test
    void falhaDepoisDeChamarOTmdbNaoDevolveAVaga() {
        // o TMDB respondeu, mas a gravação falhou (a transação da importação desfaz tudo)
        doThrow(new DataIntegrityViolationException("slug")).when(tmdbImportService).obterOuImportar(10L);
        // e o TMDB não conhece o filme/série, ou ele é adulto
        doThrow(new ResourceNotFoundException("adulto")).when(tmdbImportService).obterOuImportar(11L);
        doThrow(HttpClientErrorException.create(
                org.springframework.http.HttpStatus.NOT_FOUND, "Not Found", null, null, null)).when(tmdbClient).buscarSerie(20L);
        TmdbTvDetailDTO adulta = detalheSerie(21L);
        adulta.setAdult(true);
        doReturn(adulta).when(tmdbClient).buscarSerie(21L);

        assertThrows(DataIntegrityViolationException.class, () -> movieService.obterOuImportarIdParaVisita(10L));
        assertThrows(ResourceNotFoundException.class, () -> movieService.obterOuImportarIdParaVisita(11L));
        assertThrows(ResourceNotFoundException.class, () -> seriesService.obterOuImportarIdParaVisita(20L));
        assertThrows(ResourceNotFoundException.class, () -> seriesService.obterOuImportarIdParaVisita(21L));
        assertEquals(4, orcamento.usadas());
        verify(seriesRepository, never()).save(any());
    }

    @Test
    void tentarDeNovoDepoisDeUmaFalhaImportaNormalmente() {
        doThrow(new DataIntegrityViolationException("slug"))
                .doAnswer(inv -> filmes.computeIfAbsent(10L, this::filme)).when(tmdbImportService).obterOuImportar(10L);

        assertThrows(DataIntegrityViolationException.class, () -> movieService.obterOuImportarIdParaVisita(10L));
        assertTrue(filmes.isEmpty()); // nada ficou pela metade
        Long id = movieService.obterOuImportarIdParaVisita(10L);
        assertEquals(filmes.get(10L).getId(), id);
    }

    // ---- quem importa por dentro (grafo, Letterboxd, seeds) não passa pelos limites de visita

    @Test
    void importacaoInternaSemLoginNaoGastaNemRespeitaOOrcamentoDeVisitas() {
        esgotarOrcamentoAnonimo();
        int antes = orcamento.usadas();

        Long filme = movieService.obterOuImportarId(10L);
        Long serie = seriesService.obterOuImportarId(20L);

        assertEquals(filmes.get(10L).getId(), filme);
        assertEquals(series.get(20L).getId(), serie);
        assertEquals(antes, orcamento.usadas());
    }

    @Test
    void importacaoInternaComLoginNaoGastaOLimiteDaConta() {
        // ex.: o Letterboxd de quem está logado, que já tem o limite próprio no LimitePorUsuarioFilter
        logadoComo(1);
        for (long i = 1; i <= 30; i++) movieService.obterOuImportarId(i);
        movieService.obterOuImportarIdParaVisita(100L); // a conta ainda tem as 20 do minuto
        assertEquals(0, orcamento.usadas());
    }
}

package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.MovieCreditsDTO;
import com.lucasbarros.nitrate.dto.MovieDTO;
import com.lucasbarros.nitrate.dto.MovieSearchResultDTO;
import com.lucasbarros.nitrate.dto.MovieStatsDTO;
import com.lucasbarros.nitrate.dto.PageDTO;
import com.lucasbarros.nitrate.dto.WatchProvidersDTO;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.Review;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.services.exceptions.OrcamentoTmdbEsgotadoException;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import com.lucasbarros.nitrate.tmdb.TmdbClient;
import com.lucasbarros.nitrate.tmdb.TmdbImportService;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCastMemberDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCreditsDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCrewMemberDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieSummaryDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbWatchProvidersDTO;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Collator;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Service
public class MovieService {
    private static final int TERMO_MIN = 2;
    private static final int CATALOGO_PAGINA_MAX = 60;
    private static final int COMUNIDADE_MAX = 12;
    private static final int COMUNIDADE_MINIMO = 6; // menos que isso em alta: usa o histórico todo
    private static final long EM_ALTA_DIAS = 30;
    private static final long MELHORES_MINIMO_AVALIACOES = 2;

    @Autowired
    private MovieRepository movieRepository;

    // uma trava por filme: duas aberturas simultâneas do mesmo filme não importam em dobro
    private final TravaPorChave<Long> importacao = new TravaPorChave<>();

    @Autowired
    private TmdbClient tmdbClient;

    @Autowired
    private TmdbImportService tmdbImportService;

    @Autowired
    private ReviewRepository reviewRepository;

    @Autowired
    private PersonSlugService personSlugService;

    @Autowired
    private TitulosAlternativos titulosAlternativos;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private LimiteImportacaoVisita limiteImportacaoVisita;

    /** os filmes que mais gente registrou nos últimos dias; com pouca atividade recente, de todos os tempos */
    @Transactional(readOnly = true)
    public List<MovieDTO> emAltaNaComunidade() {
        PageRequest pagina = PageRequest.of(0, COMUNIDADE_MAX);
        List<Object[]> linhas = reviewRepository.findMaisRegistrados(
                Instant.now().minus(Duration.ofDays(EM_ALTA_DIAS)), pagina);
        if (linhas.size() < COMUNIDADE_MINIMO) {
            linhas = reviewRepository.findMaisRegistrados(Instant.EPOCH, pagina);
        }
        return filmesNaOrdem(linhas);
    }

    /** as maiores notas médias entre filmes que várias pessoas avaliaram */
    @Transactional(readOnly = true)
    public List<MovieDTO> maisBemAvaliadosPelaComunidade() {
        return filmesNaOrdem(reviewRepository.findMaisBemAvaliados(
                MELHORES_MINIMO_AVALIACOES, PageRequest.of(0, COMUNIDADE_MAX)));
    }

    /** linhas [movieId, ...] → filmes na mesma ordem */
    private List<MovieDTO> filmesNaOrdem(List<Object[]> linhas) {
        List<Long> ids = linhas.stream().map(l -> ((Number) l[0]).longValue()).toList();
        Map<Long, Movie> porId = new HashMap<>();
        movieRepository.findAllById(ids).forEach(m -> porId.put(m.getId(), m));
        List<MovieDTO> dtos = new ArrayList<>();
        for (Long id : ids) {
            Movie filme = porId.get(id);
            if (filme != null) dtos.add(new MovieDTO(filme));
        }
        return dtos;
    }

    /** o catálogo em páginas, com os filtros de gênero, década e notas; sem filtro, na ordem em que os filmes entraram */
    @Transactional(readOnly = true)
    public PageDTO<MovieDTO> catalogo(int pagina, int tamanho, CatalogoFiltro filtro) {
        int numero = Math.max(0, pagina);
        int porPagina = Math.min(Math.max(1, tamanho), CATALOGO_PAGINA_MAX);
        CatalogoConsulta.Pagina resultado = CatalogoConsulta.FILMES.buscar(entityManager, filtro, numero, porPagina);

        Map<Long, Movie> porId = new HashMap<>();
        movieRepository.findAllById(resultado.ids()).forEach(m -> porId.put(m.getId(), m));
        List<MovieDTO> itens = resultado.ids().stream().map(porId::get).filter(Objects::nonNull).map(MovieDTO::new).toList();
        int paginas = (int) Math.ceil((double) resultado.total() / porPagina);
        return new PageDTO<>(itens, numero, porPagina, resultado.total(), paginas);
    }

    /** os gêneros que aparecem no catálogo, em ordem alfabética (para o filtro) */
    @Transactional(readOnly = true)
    public List<String> generos() {
        Collator collator = Collator.getInstance(Locale.of("pt", "BR"));
        return movieRepository.findNomesDeGeneros().stream().sorted(collator).toList();
    }

    @Transactional(readOnly = true)
    public MovieDTO buscarPorId(Long id) {
        Movie filme = movieRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Filme não encontrado. Id: " + id));
        return new MovieDTO(filme);
    }

    /**
     * O filme local do tmdbId, só se ele já estiver no banco: não chama o TMDB nem grava nada.
     * É o que a renderização no servidor usa, para uma visita (de um robô, inclusive) nunca importar.
     */
    @Transactional(readOnly = true)
    public MovieDTO consultarPorTmdbId(Long tmdbId) {
        Movie filme = movieRepository.findByTmdbId(tmdbId)
                .orElseThrow(() -> new ResourceNotFoundException("Filme não está no catálogo. Id do TMDB: " + tmdbId));
        return new MovieDTO(filme);
    }

    // busca direto no TMDB; os filmes que já estão no banco vêm com o id local preenchido.
    // sem @Transactional para não segurar uma conexão do banco enquanto espera o TMDB
    public List<MovieSearchResultDTO> pesquisar(String termo) {
        List<MovieSearchResultDTO> resultados = new ArrayList<>();
        List<TmdbMovieSummaryDTO> encontrados = pesquisarNoTmdb(termo);
        if (encontrados.isEmpty()) {
            return resultados;
        }

        List<Long> tmdbIds = new ArrayList<>();
        for (TmdbMovieSummaryDTO resumo : encontrados) {
            tmdbIds.add(resumo.getId());
        }
        Map<Long, Movie> localPorTmdbId = new HashMap<>();
        for (Movie filme : movieRepository.findByTmdbIdIn(tmdbIds)) {
            localPorTmdbId.put(filme.getTmdbId(), filme);
        }

        for (TmdbMovieSummaryDTO resumo : encontrados) {
            resultados.add(new MovieSearchResultDTO(resumo, localPorTmdbId.get(resumo.getId()),
                    Relevancia.outroNome(termo, resumo.getTitle(), resumo.titulos())));
        }
        return resultados;
    }

    /**
     * os filmes que o TMDB acha para o termo, sem os ids locais (a busca global junta tudo numa consulta
     * só). O termo pode estar em qualquer língua: quem bateu por um título que não vemos vem com os
     * títulos em outras línguas (getOutrosTitulos)
     */
    public List<TmdbMovieSummaryDTO> pesquisarNoTmdb(String termo) {
        if (termo == null || termo.trim().length() < TERMO_MIN) {
            return List.of();
        }
        return BuscaTolerante.pesquisar(termo.trim(),
                t -> tmdbClient.pesquisarFilmes(t).getResults(),
                TmdbMovieSummaryDTO::getId,
                TmdbMovieSummaryDTO::titulos,
                estranhos -> titulosAlternativos.completar(TitulosAlternativos.Tipo.FILME, estranhos,
                        TmdbMovieSummaryDTO::getId, TmdbMovieSummaryDTO::setOutrosTitulos));
    }

    // trava por filme: duas requisições simultâneas para o mesmo filme não podem importar em dobro
    // (o tmdbId é único); filmes diferentes importam em paralelo. A importação roda e faz commit
    // na sua própria transação.
    // filme novo não invalida o grafo: ele entra na próxima montagem (ver MovieGraphCache)
    public Long obterOuImportarId(Long tmdbId) {
        return importacao.executar(tmdbId, () -> tmdbImportService.obterOuImportar(tmdbId).getId());
    }

    /**
     * Como obterOuImportarId, mas para quem abre o filme (GET /movies/tmdb/{id}): filme novo só é
     * importado dentro do limite da conta ou do orçamento dos visitantes sem login (LimiteImportacaoVisita).
     * Filme que já está no banco não gasta nada; bloqueado, não chama o TMDB nem grava.
     */
    public Long obterOuImportarIdParaVisita(Long tmdbId) {
        Long existente = movieRepository.findByTmdbId(tmdbId).map(Movie::getId).orElse(null);
        if (existente != null) return existente;
        return importacao.executar(tmdbId, () -> {
            // quem esperou a trava pode encontrar o filme importado pela outra requisição: sem gastar o limite
            Long importado = movieRepository.findByTmdbId(tmdbId).map(Movie::getId).orElse(null);
            if (importado != null) return importado;
            LimiteImportacaoVisita.Autorizacao autorizacao = limiteImportacaoVisita.autorizar();
            try {
                return tmdbImportService.obterOuImportar(tmdbId).getId();
            } catch (OrcamentoTmdbEsgotadoException e) {
                // a chamada nem saiu para o TMDB: a vaga volta. Qualquer outra falha (404, adulto,
                // erro ao gravar) já gastou a chamada e fica contada
                autorizacao.devolver();
                throw e;
            }
        });
    }

    @Transactional(readOnly = true)
    public MovieDTO buscarPorSlug(String slug) {
        Movie filme = movieRepository.findBySlug(slug)
                .orElseThrow(() -> new ResourceNotFoundException("Filme não encontrado: " + slug));
        return new MovieDTO(filme);
    }

    // créditos mudam pouco: guardamos em memória por um dia para não consultar o TMDB a cada visita
    private static final Duration VALIDADE_CREDITOS = Duration.ofHours(24);
    private static final int MAX_ELENCO = 30;
    private final Map<Long, CreditosEmCache> cacheCreditos = CacheLimitado.novo(VALIDADE_CREDITOS);

    private record CreditosEmCache(MovieCreditsDTO creditos, Instant em) {}

    public MovieCreditsDTO creditos(Long id) {
        Movie filme = movieRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Filme não encontrado. Id: " + id));
        CreditosEmCache emCache = cacheCreditos.get(filme.getTmdbId());
        if (emCache != null && emCache.em().plus(VALIDADE_CREDITOS).isAfter(Instant.now())) {
            return emCache.creditos();
        }

        TmdbMovieDetailDTO detalhe = tmdbClient.buscarDetalhesComCreditos(filme.getTmdbId());
        TmdbCreditsDTO creditos = detalhe.getCredits();
        List<MovieCreditsDTO.Person> direcao = new ArrayList<>();
        List<MovieCreditsDTO.Person> elenco = new ArrayList<>();
        if (creditos != null) {
            List<TmdbCrewMemberDTO> diretores = creditos.getCrew().stream()
                    .filter(membro -> "Director".equals(membro.getJob()))
                    .toList();
            List<TmdbCastMemberDTO> ordenado = new ArrayList<>(creditos.getCast());
            ordenado.sort(Comparator.comparing(m -> m.getOrder() == null ? Integer.MAX_VALUE : m.getOrder()));
            List<TmdbCastMemberDTO> principais = ordenado.subList(0, Math.min(MAX_ELENCO, ordenado.size()));

            // o link de cada pessoa usa o slug ("/person/ben-stiller")
            Map<Long, String> nomes = new HashMap<>();
            diretores.forEach(membro -> nomes.put(membro.getId(), membro.getName()));
            principais.forEach(membro -> nomes.put(membro.getId(), membro.getName()));
            Map<Long, String> slugs = personSlugService.slugs(nomes);

            for (TmdbCrewMemberDTO membro : diretores) {
                direcao.add(new MovieCreditsDTO.Person(membro.getId(), membro.getName(), null, membro.getProfilePath(),
                        slugs.get(membro.getId())));
            }
            for (TmdbCastMemberDTO membro : principais) {
                elenco.add(new MovieCreditsDTO.Person(membro.getId(), membro.getName(), membro.getCharacter(),
                        membro.getProfilePath(), slugs.get(membro.getId())));
            }
        }
        String tagline = detalhe.getTagline() == null || detalhe.getTagline().isBlank() ? null : detalhe.getTagline();
        Integer duracao = detalhe.getRuntime() == null || detalhe.getRuntime() <= 0 ? null : detalhe.getRuntime();
        MovieCreditsDTO resultado = new MovieCreditsDTO(direcao, elenco, detalhe.getBackdropPath(), tagline, duracao);
        cacheCreditos.put(filme.getTmdbId(), new CreditosEmCache(resultado, Instant.now()));
        return resultado;
    }

    @Transactional(readOnly = true)
    public MovieStatsDTO estatisticas(Long id) {
        Movie filme = movieRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Filme não encontrado. Id: " + id));

        // o registro mais recente de cada pessoa (reassistidos não contam duas vezes), já agrupado
        // pela nota no banco: só voltam umas dez linhas, e não todas as reviews do filme
        Map<String, Integer> distribuicao = new LinkedHashMap<>();
        for (double nota = 0.5; nota <= 5.0; nota += 0.5) distribuicao.put(String.valueOf(nota), 0);
        int pessoas = 0;
        int comNota = 0;
        int curtidas = 0;
        double soma = 0;
        for (Object[] linha : reviewRepository.contarNotasDoFilme(filme.getId())) {
            int quantas = ((Number) linha[1]).intValue();
            pessoas += quantas;
            curtidas += linha[2] == null ? 0 : ((Number) linha[2]).intValue();
            if (linha[0] != null) {
                double nota = ((Number) linha[0]).doubleValue();
                comNota += quantas;
                soma += nota * quantas;
                distribuicao.merge(String.valueOf(nota), quantas, Integer::sum);
            }
        }
        Double media = comNota == 0 ? null : Math.round(soma / comNota * 10) / 10.0;
        return new MovieStatsDTO(media, comNota, pessoas, curtidas, distribuicao);
    }

    // disponibilidade muda (entra e sai de catálogo), mas não de hora em hora
    private static final Duration VALIDADE_PROVEDORES = Duration.ofHours(12);
    private static final String PAIS = "BR";
    private final Map<Long, ProvedoresEmCache> cacheProvedores = CacheLimitado.novo(VALIDADE_PROVEDORES);

    private record ProvedoresEmCache(WatchProvidersDTO provedores, Instant em) {}

    public WatchProvidersDTO ondeAssistir(Long id) {
        Movie filme = movieRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Filme não encontrado. Id: " + id));
        ProvedoresEmCache emCache = cacheProvedores.get(filme.getTmdbId());
        if (emCache != null && emCache.em().plus(VALIDADE_PROVEDORES).isAfter(Instant.now())) {
            return emCache.provedores();
        }

        TmdbWatchProvidersDTO.Country brasil = tmdbClient.buscarOndeAssistir(filme.getTmdbId()).getResults().get(PAIS);
        WatchProvidersDTO resultado = brasil == null
                ? WatchProvidersDTO.vazio()
                : new WatchProvidersDTO(
                        brasil.getLink(),
                        provedores(brasil.getFlatrate()),
                        provedores(concat(brasil.getFree(), brasil.getAds())),
                        provedores(brasil.getRent()),
                        provedores(brasil.getBuy()));
        cacheProvedores.put(filme.getTmdbId(), new ProvedoresEmCache(resultado, Instant.now()));
        return resultado;
    }

    static List<TmdbWatchProvidersDTO.Provider> concat(List<TmdbWatchProvidersDTO.Provider> a,
                                                             List<TmdbWatchProvidersDTO.Provider> b) {
        List<TmdbWatchProvidersDTO.Provider> todos = new ArrayList<>(a);
        todos.addAll(b);
        return todos;
    }

    // na ordem de destaque do JustWatch, sem repetir o mesmo serviço
    static List<WatchProvidersDTO.Provider> provedores(List<TmdbWatchProvidersDTO.Provider> lista) {
        List<TmdbWatchProvidersDTO.Provider> ordenada = new ArrayList<>(lista);
        ordenada.sort(Comparator.comparingInt(TmdbWatchProvidersDTO.Provider::getDisplayPriority));
        Map<Long, WatchProvidersDTO.Provider> unicos = new LinkedHashMap<>();
        for (TmdbWatchProvidersDTO.Provider p : ordenada) {
            unicos.putIfAbsent(p.getProviderId(), new WatchProvidersDTO.Provider(p.getProviderId(), p.getProviderName(), p.getLogoPath()));
        }
        return new ArrayList<>(unicos.values());
    }
}

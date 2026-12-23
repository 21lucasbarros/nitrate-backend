package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.config.SegundoPlano;
import com.lucasbarros.nitrate.dto.FranchiseCatalogItemDTO;
import com.lucasbarros.nitrate.dto.FranchiseDTO;
import com.lucasbarros.nitrate.dto.FranchiseSummaryDTO;
import com.lucasbarros.nitrate.entities.Franchise;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.Series;
import com.lucasbarros.nitrate.repositories.FranchiseRepository;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.SeriesRepository;
import com.lucasbarros.nitrate.repositories.SeriesReviewRepository;
import com.lucasbarros.nitrate.services.CatalogoDeFranquias.Entrada;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import com.lucasbarros.nitrate.tmdb.TmdbClient;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCastMemberDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCollectionDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCollectionDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbTvDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbTvSummaryDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * Franquias. Toda coleção do TMDB de um filme importado vira uma linha (nome, endereço e id da
 * coleção); os filmes vêm do TMDB, com todos os da saga, inclusive os que ainda não estão no Nitrate
 * e os anunciados. As conhecidas estão no catálogo (CatalogoDeFranquias), que diz de onde vêm os
 * filmes (coleções, avulsos e as franquias que são parte dela), a ficha e as relações; só elas
 * aparecem na busca e no catálogo. As outras continuam com a página, pelo endereço.
 */
@Service
public class FranchiseService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(FranchiseService.class);
    private static final int TAMANHO_MAX = 100;
    // abaixo disso a média do TMDB é ruído (um ou dois votos), como na filmografia das pessoas
    private static final int VOTOS_MINIMOS_TMDB = 5;

    // a lista de filmes de uma saga muda pouco (um anúncio, uma data): uma consulta a cada poucas horas
    private static final Duration VALIDADE_COLECAO = Duration.ofHours(6);
    private final Map<Long, ColecaoEmCache> cacheColecao = CacheLimitado.novo(VALIDADE_COLECAO);

    private record ColecaoEmCache(TmdbCollectionDetailDTO colecao, Instant em) {}

    // o TMDB põe "Coleção" no nome de toda saga ("Toy Story: Coleção", "Duna - Coleção", "Alien Collection")
    private static final Pattern SUFIXO_COLECAO = Pattern.compile(
            "\\s*(?:[:\\-–(]\\s*)?\\b(?:Cole[cç][aã]o|Collection)\\)?\\s*$", Pattern.CASE_INSENSITIVE);

    private static final CatalogoDeFranquias CATALOGO = CatalogoDeFranquias.padrao();

    @Autowired private FranchiseRepository franchiseRepository;
    @Autowired private MovieRepository movieRepository;
    @Autowired private ReviewRepository reviewRepository;
    @Autowired private TmdbClient tmdbClient;
    @Autowired private SeriesRepository seriesRepository;
    @Autowired private SeriesReviewRepository seriesReviewRepository;
    @Autowired private PersonSlugService personSlugService;
    @Autowired private SegundoPlano segundoPlano;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private ApplicationEventPublisher eventos;

    /** o catálogo terminou de sincronizar na subida (as linhas de tb_franchise estão no lugar) */
    public record CatalogoSincronizado() {}

    /** a saga com os filmes como a página mostra (e como a conquista conta) */
    /**
     * `filmes`: todos os da página. `nucleo`: os que contam na relíquia da franquia (todos, menos os
     * só das partes numa franquia que não é universo). `partes`: as séries juntadas a ela, cada uma
     * com a relíquia própria (ver CatalogoDeFranquias.Parte).
     */
    public record Saga(Franchise franquia, TmdbCollectionDetailDTO colecao, List<TmdbCollectionDetailDTO.Part> filmes,
                       Set<Long> nucleo, List<ParteDaSaga> partes) {

        public Saga(Franchise franquia, TmdbCollectionDetailDTO colecao, List<TmdbCollectionDetailDTO.Part> filmes) {
            this(franquia, colecao, filmes, idsDe(filmes), List.of());
        }

        /** todos os da página que já estrearam, os fora da série oficial também (as eras mostram, a relíquia não conta) */
        public Set<Long> lancadosTodos() {
            String hoje = LocalDate.now().toString();
            Set<Long> ids = new LinkedHashSet<>();
            for (TmdbCollectionDetailDTO.Part filme : filmes) {
                if (estreou(filme.getReleaseDate(), hoje)) ids.add(filme.getId());
            }
            return ids;
        }

        /** os do núcleo já lançados (filme anunciado não dá para ter visto) e da série oficial */
        public Set<Long> lancados() {
            return FranchiseService.lancados(filmes.stream().filter(f -> nucleo.contains(f.getId())).toList());
        }

        public Set<Long> tmdbIds() {
            Set<Long> ids = new LinkedHashSet<>();
            filmes.forEach(f -> ids.add(f.getId()));
            return ids;
        }

        /** o nome do catálogo ou, nas outras, o da coleção sem o "Coleção" */
        public String nome() {
            return nomeDeExibicao(colecao.getName() != null ? colecao.getName() : franquia.getName());
        }
    }

    /** uma parte da franquia na página: `chave` é a da relíquia dela; os filmes, em ordem de lançamento */
    public record ParteDaSaga(String slug, Long chave, String nome, String posterPath, List<TmdbCollectionDetailDTO.Part> filmes) {

        public Set<Long> lancados() {
            return FranchiseService.lancados(filmes);
        }

        public Set<Long> tmdbIds() {
            return idsDe(filmes);
        }
    }

    // os já lançados e da série oficial
    private static Set<Long> lancados(List<TmdbCollectionDetailDTO.Part> filmes) {
        String hoje = LocalDate.now().toString();
        Set<Long> ids = new LinkedHashSet<>();
        for (TmdbCollectionDetailDTO.Part filme : filmes) {
            String data = filme.getReleaseDate();
            if (estreou(data, hoje) && !foraDaSerie(filme.getId())) ids.add(filme.getId());
        }
        return ids;
    }

    // o TMDB manda data vazia no anunciado sem estreia marcada
    private static boolean estreou(String data, String hoje) {
        return data != null && !data.isBlank() && data.compareTo(hoje) <= 0;
    }

    private static Set<Long> idsDe(List<TmdbCollectionDetailDTO.Part> filmes) {
        Set<Long> ids = new LinkedHashSet<>();
        filmes.forEach(f -> ids.add(f.getId()));
        return ids;
    }

    // filmes que o TMDB põe na coleção mas não são da série oficial: aparecem na página, marcados,
    // e não contam no progresso nem nas conquistas. 36670: "Nunca Mais Outra Vez" (007, 1983)
    private static final Set<Long> FORA_DA_SERIE = Set.of(36670L);

    public static boolean foraDaSerie(Long tmdbId) {
        return FORA_DA_SERIE.contains(tmdbId);
    }

    // os ids sintéticos das franquias montadas que têm ordem da história (ver o catálogo)
    private static final long MCU = 9_000_000_001L;
    private static final long DCU = 9_000_000_002L;

    /**
     * A coleção principal de uma que o catálogo juntou a outra (Prometheus → Alien, Superman (DCU) →
     * DCU); nulo se ela é a principal ou não está no catálogo.
     */
    public static Long colecaoPrincipal(Long colecao) {
        Long principal = CATALOGO.porColecao(colecao).map(Entrada::principal).orElse(null);
        return principal == null || principal.equals(colecao) ? null : principal;
    }

    /**
     * A franquia do catálogo de um filme, pela chave da linha: a da coleção dele, se ela está no
     * catálogo (Homem de Ferro, e não o MCU); senão, a mais específica que lista o filme como avulso
     * (Rogue One → Star Wars, Doutor Estranho → MCU). Nulo se nenhuma.
     */
    public static Long franquiaNoCatalogo(Long colecao, Long tmdbId) {
        Optional<Entrada> pelaColecao = CATALOGO.porColecao(colecao);
        if (pelaColecao.isPresent()) return pelaColecao.get().principal();
        List<Entrada> avulso = CATALOGO.comFilmeAvulso(tmdbId);
        return avulso.isEmpty() ? null : avulso.getFirst().principal();
    }

    /** a entrada do catálogo desta linha, se ela é uma franquia conhecida */
    public Optional<Entrada> doCatalogo(Franchise franquia) {
        return CATALOGO.porPrincipal(franquia.getTmdbCollectionId());
    }

    /** se a franquia é do catálogo: só essas aparecem na busca */
    public boolean catalogada(Franchise franquia) {
        return doCatalogo(franquia).isPresent();
    }

    /** a franquia que responde por esta: a da coleção principal, se esta foi juntada a ela */
    public Franchise principal(Franchise franquia) {
        Long principal = colecaoPrincipal(franquia.getTmdbCollectionId());
        if (principal == null) return franquia;
        return franchiseRepository.findFirstByTmdbCollectionId(principal).orElse(franquia);
    }

    /** um título na ordem da história: filme ou série (os ids do TMDB de um e de outro se repetem) */
    public record NaHistoria(boolean serie, Long tmdbId) {}

    private static NaHistoria filme(long tmdbId) { return new NaHistoria(false, tmdbId); }
    private static NaHistoria serie(long tmdbId) { return new NaHistoria(true, tmdbId); }

    /**
     * A ordem da história, pela chave da franquia, quando ela é outra que a de lançamento. Entram os
     * filmes e as séries que contam a história principal; os que ficam de fora (antologias, Legends,
     * especiais) a página mostra à parte.
     */
    private static final Map<Long, List<NaHistoria>> CRONOLOGIA = Map.of(
            // Prometheus (2093), Covenant (2104), Alien: Earth (2120), Alien (2122), Romulus (2142) e a
            // continuação, Aliens (2179), Alien 3 (2179) e A Ressurreição (2381)
            8091L, List.of(filme(70981), filme(126889), serie(157239), filme(348), filme(945961), filme(1434936),
                    filme(679), filme(8077), filme(8078)),
            // Jovens Jedi e The Acolyte (Alta República), I, Histórias dos Jedi, II, The Clone Wars,
            // Histórias do Submundo, III, The Bad Batch, Histórias do Império, Maul, Han Solo, Obi-Wan,
            // Andor, Rebels, Rogue One, IV, V, VI, The Mandalorian, Boba Fett, Skeleton Crew, Ahsoka,
            // A Resistência, VII, VIII e IX
            10L, List.of(serie(202998), serie(114479), filme(1893), serie(203085), filme(1894), serie(4194),
                    serie(288055), filme(1895), serie(105971), serie(251091), serie(289219), filme(348350),
                    serie(92830), serie(83867), serie(60554), filme(330459), filme(11), filme(1891), filme(1892),
                    serie(82856), serie(115036),
                    serie(202879), serie(114461), serie(79093), filme(140607), filme(181808), filme(181812)),
            // A Caçada (1719); depois, na ordem em que se passa: Predador (1987), Predador 2 (1997), os
            // Alien vs. Predador (2004 e 2007), Predadores (2010), O Predador (2018) e Terras Selvagens
            399L, List.of(filme(766507), filme(106), filme(169), filme(395), filme(440), filme(34851),
                    filme(346910), filme(1242898)),
            // o 3 (Tóquio) se passa durante o 6; Hobbs & Shaw entre o 8 e o 9; o 10 continua no 11
            9485L, List.of(filme(9799), filme(584), filme(13804), filme(51497), filme(82992), filme(9615),
                    filme(168259), filme(337339), filme(384018), filme(385128), filme(385687), filme(755679)),
            // O Primeiro Vingador (1943) e a Capitã Marvel (1995) antes de tudo; Viúva Negra e De Volta
            // ao Lar na mesma semana de Guerra Civil; a TVA depois do Ultimato
            MCU, List.of(filme(1771), filme(299537), filme(1726), filme(10138), filme(1724), filme(10195),
                    filme(24428), filme(68721), filme(76338), filme(100402), filme(118340), filme(283995),
                    filme(99861), filme(102899), filme(271110), filme(497698), filme(284054), filme(315635),
                    filme(284052), filme(284053), filme(299536), filme(363088), filme(299534), serie(84958),
                    serie(85271), serie(88396), filme(429617), filme(566525), filme(524434), serie(88329),
                    filme(634649), filme(453395), serie(92749), filme(616037), serie(92783), serie(92782),
                    filme(505642), filme(640146), filme(447365), serie(114472), filme(609681), serie(122226),
                    serie(138501), filme(533535), filme(822119), filme(986056), serie(202555), serie(114471),
                    serie(138503), filme(617126), filme(969681), serie(213375), filme(1003596), filme(1003598)),
            // O Esquadrão Suicida (2021) e Besouro Azul (2023) vieram antes e continuam valendo; Comando
            // das Criaturas abre o universo; Pacificador T2 logo depois do Superman
            DCU, List.of(filme(436969), filme(565770), serie(219543), filme(1061474), serie(110492), filme(1081003), filme(1400940),
                    serie(95350), filme(1523140)));

    /** a ordem da história dos títulos que estão na página; vazia se a franquia não tem uma */
    static List<NaHistoria> cronologia(Long colecao, Set<Long> filmes, Set<Long> series) {
        if (colecao == null) return List.of();
        return CRONOLOGIA.getOrDefault(colecao, List.of()).stream()
                .filter(t -> (t.serie() ? series : filmes).contains(t.tmdbId()))
                .toList();
    }

    // o elenco de um filme lançado não muda; o de um anunciado pode aparecer a qualquer momento
    private static final Duration VALIDADE_ELENCO = Duration.ofDays(1);
    // o protagonista de um filme de equipe pode ser o quinto dos créditos (o Hulk em Guerra Infinita)
    private static final int ELENCO_PRINCIPAL = 5;
    private final Map<Long, ElencoEmCache> cacheElenco = CacheLimitado.novo(VALIDADE_ELENCO);

    private record ElencoEmCache(List<Eras.Ator> elenco, Instant em) {}

    /**
     * As eras da franquia (ver Eras): o elenco principal de cada filme vem do TMDB, todos de uma
     * vez em paralelo na primeira visita e guardados. Vazio se a franquia não tem eras.
     */
    public List<Eras.Era> eras(Saga saga) {
        // num universo o protagonista muda a cada filme: não há eras; com partes, a página já se divide por elas
        Optional<Entrada> entrada = CATALOGO.porPrincipal(saga.colecao().getId());
        if (entrada.map(e -> e.tipo() == CatalogoDeFranquias.Tipo.UNIVERSO || !e.partes().isEmpty()).orElse(false)) {
            return List.of();
        }
        List<Long> ordem = new ArrayList<>(saga.tmdbIds());
        Map<Long, List<Eras.Ator>> elencos = new ConcurrentHashMap<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Long filme : ordem) executor.submit(() -> elencos.put(filme, elenco(filme)));
        }
        return Eras.dividir(ordem, elencos, saga.lancadosTodos(), entrada.map(CATALOGO::personagem).orElse(List.of()));
    }

    /** se a franquia desta saga vale relíquias de era (ver Hierarquia); fora do catálogo, sim */
    public boolean erasValem(Saga saga) {
        return erasValemNa(saga.colecao().getId());
    }

    /** idem, pela chave da franquia (a franchise_tmdb_id da era) */
    public boolean erasValemNa(Long colecao) {
        return CATALOGO.porPrincipal(colecao).map(e -> Hierarquia.erasValem(CATALOGO, e)).orElse(true);
    }

    /** a chave desta franquia, se ela é um universo: as partes e os outros capítulos dela não valem relíquia própria */
    public Optional<Long> chaveDoUniverso(Saga saga) {
        return CATALOGO.porPrincipal(saga.colecao().getId()).flatMap(Hierarquia::universoDasPartes).map(Entrada::principal);
    }

    /**
     * A chave do universo de que a franquia desta saga é capítulo (ver Hierarquia); vazio se ela vale
     * relíquia própria. Lança exceção se o TMDB falhar no meio da conta: sem todos os filmes, a
     * sobreposição sairia errada.
     */
    public Optional<Long> capituloDe(Saga saga) {
        return CATALOGO.porPrincipal(saga.colecao().getId()).flatMap(this::universoDoCapitulo).map(Entrada::principal);
    }

    /**
     * O mesmo pela chave de uma FRANQUIA_COMPLETA já concedida: a de uma franquia do catálogo, a de uma
     * parte (capítulo se a dona é universo) ou a de uma coleção fora do catálogo (relíquia própria).
     */
    public Optional<Long> capituloDaChave(Long chave) {
        Optional<Entrada> entrada = CATALOGO.porPrincipal(chave);
        if (entrada.isPresent()) return universoDoCapitulo(entrada.get()).map(Entrada::principal);
        for (Entrada dona : CATALOGO.todas()) {
            for (CatalogoDeFranquias.Parte parte : dona.partes()) {
                if (chave.equals(parte.chave())) return Hierarquia.universoDasPartes(dona).map(Entrada::principal);
            }
        }
        return Optional.empty();
    }

    // o universo de cada franquia que aparece em um (os filmes mudam pouco, como as coleções)
    private final Map<String, Optional<Long>> cacheUniverso = CacheLimitado.novo(VALIDADE_COLECAO);

    private Optional<Entrada> universoDoCapitulo(Entrada franquia) {
        Optional<Entrada> pelaEstrutura = Hierarquia.universoPelaEstrutura(CATALOGO, franquia);
        if (pelaEstrutura.isPresent()) return pelaEstrutura;
        List<Entrada> candidatos = Hierarquia.universosEmQueAparece(CATALOGO, franquia);
        if (candidatos.isEmpty()) return Optional.empty();
        Optional<Long> emCache = cacheUniverso.get(franquia.slug());
        if (emCache == null) {
            Set<Long> daFranquia = lancadosConferidos(franquia);
            Entrada escolhido = null;
            double maior = 0;
            for (Entrada universo : candidatos) {
                Set<Long> doUniverso = lancadosConferidos(universo);
                double sobreposicao = Hierarquia.sobreposicao(daFranquia, doUniverso);
                if (Hierarquia.absorvida(daFranquia, doUniverso) && sobreposicao > maior) {
                    escolhido = universo;
                    maior = sobreposicao;
                }
            }
            emCache = Optional.ofNullable(escolhido).map(Entrada::principal);
            cacheUniverso.put(franquia.slug(), emCache);
        }
        return emCache.flatMap(CATALOGO::porPrincipal);
    }

    /**
     * Os capítulos de um universo que não são partes dele: as franquias que são PARTE_DE dele
     * (Homem-Aranha (MCU)) e as que aparecem nele com mais da metade dos filmes (Hulk), cada uma com
     * os filmes da relíquia dela. Vazia fora de universo. As partes já vêm na saga.
     */
    public List<ParteDaSaga> outrosCapitulos(Saga saga) {
        Long universo = chaveDoUniverso(saga).orElse(null);
        if (universo == null) return List.of();
        List<Entrada> capitulos = capitulosDoUniverso(universo);
        if (capitulos.isEmpty()) return List.of();
        Map<Long, Franchise> linhas = new HashMap<>();
        franchiseRepository.findByTmdbCollectionIdIn(capitulos.stream().map(Entrada::principal).toList())
                .forEach(f -> linhas.putIfAbsent(f.getTmdbCollectionId(), f));
        List<ParteDaSaga> outros = new ArrayList<>();
        for (Entrada capitulo : capitulos) {
            Franchise linha = linhas.get(capitulo.principal());
            if (linha == null) continue;
            Saga dele = saga(linha);
            List<TmdbCollectionDetailDTO.Part> nucleo = dele.filmes().stream().filter(f -> dele.nucleo().contains(f.getId())).toList();
            outros.add(new ParteDaSaga(linha.getSlug(), capitulo.principal(), capitulo.nome(), dele.colecao().getPosterPath(), nucleo));
        }
        return outros;
    }

    // o último total de capítulos calculado com sucesso por universo: o perfil só lê daqui (nunca o TMDB, que
    // pode estar lento ou fora); uma falha depois não apaga o total que já valia
    private final Map<Long, Integer> totaisDeCapitulos = new ConcurrentHashMap<>();

    /**
     * Quantos capítulos o universo tem (as partes e os outros); nulo se não é universo. Pode consultar o
     * TMDB (a sobreposição): fora do caminho das requisições, ver calcularTotaisDeCapitulos.
     */
    public Integer totalDeCapitulos(Long universo) {
        Optional<Entrada> entrada = CATALOGO.porPrincipal(universo).filter(e -> e.tipo() == CatalogoDeFranquias.Tipo.UNIVERSO);
        if (entrada.isEmpty()) return null;
        int total = entrada.get().partes().size() + capitulosDoUniverso(universo).size();
        totaisDeCapitulos.put(universo, total);
        return total;
    }

    /** o "6 de 9" do perfil: o último total calculado, só da memória; nulo antes do primeiro cálculo */
    public Integer totalDeCapitulosConhecido(Long universo) {
        return totaisDeCapitulos.get(universo);
    }

    /**
     * Calcula o total de cada universo do catálogo, no fim da sincronização (com as coleções já no cache).
     * O universo que falhar fica com o total de antes (ou sem total) e os outros seguem.
     */
    void calcularTotaisDeCapitulos() {
        for (Entrada entrada : CATALOGO.todas()) {
            if (entrada.tipo() != CatalogoDeFranquias.Tipo.UNIVERSO) continue;
            try {
                totalDeCapitulos(entrada.principal());
            } catch (Exception e) {
                log.warn("Falha ao contar os capítulos do universo {}: {}", entrada.slug(), e.getMessage());
            }
        }
    }

    // as franquias do catálogo que são capítulo do universo; a sobreposição só é medida nas que aparecem nele
    private List<Entrada> capitulosDoUniverso(Long universo) {
        return CATALOGO.todas().stream().filter(e -> {
            Optional<Entrada> pelaEstrutura = Hierarquia.universoPelaEstrutura(CATALOGO, e);
            if (pelaEstrutura.isPresent()) return universo.equals(pelaEstrutura.get().principal());
            boolean aparece = Hierarquia.universosEmQueAparece(CATALOGO, e).stream().anyMatch(u -> universo.equals(u.principal()));
            return aparece && universoDoCapitulo(e).map(u -> universo.equals(u.principal())).orElse(false);
        }).toList();
    }

    /**
     * Os filmes lançados que contam na relíquia da franquia (os mesmos de Saga.lancados), mas sem
     * tolerar falha: a página segue sem a coleção que o TMDB não trouxe; a sobreposição, não.
     */
    Set<Long> lancadosConferidos(Entrada entrada) {
        List<TmdbCollectionDetailDTO.Part> filmes = new ArrayList<>(conferidos(entrada, new HashSet<>()));
        if (entrada.partesContam()) {
            for (CatalogoDeFranquias.Parte parte : entrada.partes()) filmes.addAll(conferidos(parte.colecoes(), parte.filmes()));
        }
        return lancados(ordenados(filmes));
    }

    // como partes(entrada), mas falhando junto com o TMDB
    private List<TmdbCollectionDetailDTO.Part> conferidos(Entrada entrada, Set<String> visitadas) {
        if (!visitadas.add(entrada.slug())) return List.of();
        List<TmdbCollectionDetailDTO.Part> filmes = new ArrayList<>(conferidos(entrada.colecoes(), entrada.filmes()));
        for (Entrada filha : CATALOGO.filhas(entrada)) {
            filmes.addAll(conferidos(filha, visitadas));
            for (CatalogoDeFranquias.Parte parte : filha.partes()) filmes.addAll(conferidos(parte.colecoes(), parte.filmes()));
        }
        return filmes;
    }

    private List<TmdbCollectionDetailDTO.Part> conferidos(List<Long> colecoes, List<Long> avulsos) {
        List<TmdbCollectionDetailDTO.Part> filmes = Collections.synchronizedList(new ArrayList<>());
        List<Exception> falhas = Collections.synchronizedList(new ArrayList<>());
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Long colecao : colecoes) executor.submit(() -> {
                try {
                    filmes.addAll(colecao(colecao).getParts());
                } catch (Exception e) {
                    falhas.add(e);
                }
            });
            for (Long filme : avulsos) executor.submit(() -> {
                try {
                    filmes.add(filmeAvulso(filme));
                } catch (Exception e) {
                    falhas.add(e);
                }
            });
        }
        if (!falhas.isEmpty()) throw new IllegalStateException("Filmes incompletos no TMDB: " + falhas.getFirst().getMessage(), falhas.getFirst());
        return new ArrayList<>(filmes);
    }

    private List<Eras.Ator> elenco(Long tmdbId) {
        ElencoEmCache emCache = cacheElenco.get(tmdbId);
        if (emCache != null && emCache.em().plus(VALIDADE_ELENCO).isAfter(Instant.now())) return emCache.elenco();
        List<Eras.Ator> elenco = new ArrayList<>();
        try {
            TmdbMovieDetailDTO detalhe = tmdbClient.buscarDetalhesComCreditos(tmdbId);
            if (detalhe != null && detalhe.getCredits() != null) {
                detalhe.getCredits().getCast().stream()
                        .sorted(Comparator.comparing(TmdbCastMemberDTO::getOrder, Comparator.nullsLast(Comparator.naturalOrder())))
                        .limit(ELENCO_PRINCIPAL)
                        .forEach(c -> elenco.add(new Eras.Ator(c.getId(), c.getName(), c.getProfilePath(), c.getCharacter())));
            }
        } catch (Exception e) {
            // sem o elenco, o filme fica sem era; não guarda, para tentar de novo na próxima
            log.warn("Falha ao buscar o elenco do filme {}: {}", tmdbId, e.getMessage());
            return elenco;
        }
        cacheElenco.put(tmdbId, new ElencoEmCache(List.copyOf(elenco), Instant.now()));
        return elenco;
    }

    /** "Toy Story: Coleção" → "Toy Story" */
    public static String nomeDeExibicao(String nome) {
        if (nome == null) return "";
        String limpo = SUFIXO_COLECAO.matcher(nome.trim()).replaceFirst("").trim();
        return limpo.isEmpty() ? nome.trim() : limpo;
    }

    /** "O Senhor dos Anéis: Coleção" → "o-senhor-dos-aneis"; sem letras latinas, "franquia-{id}" */
    static String base(Franchise franquia) {
        String texto = MovieSlugService.slugify(nomeDeExibicao(franquia.getName()), TAMANHO_MAX);
        return texto.isEmpty() ? "franquia-" + franquia.getId() : texto;
    }

    /** endereço de uma franquia nova (já salva, para ter id) */
    public void atribuirSlug(Franchise franquia) {
        if (franquia.getSlug() != null) return;
        franquia.setSlug(MovieSlugService.livre(base(franquia), franchiseRepository::existsBySlug));
    }

    /**
     * Na subida: preenche o endereço das franquias que ainda não têm, tudo de uma vez (como os slugs
     * dos filmes), e manda para o segundo plano o acerto com o catálogo, que consulta o TMDB.
     */
    @Override
    public void run(ApplicationArguments args) {
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            List<Franchise> semSlug = franchiseRepository.findBySlugIsNull();
            if (semSlug.isEmpty()) return;
            Set<String> usados = new HashSet<>(franchiseRepository.findAllSlugs());
            for (Franchise franquia : semSlug) {
                String slug = MovieSlugService.livre(base(franquia), usados::contains);
                usados.add(slug);
                franquia.setSlug(slug);
            }
            franchiseRepository.saveAll(semSlug);
            log.info("slug gerado para {} franquia(s)", semSlug.size());
        });
        segundoPlano.enviar(this::sincronizarCatalogo, "catálogo de franquias");
    }

    /**
     * Acerta o banco com o catálogo: descobre a coleção das franquias antigas (que só tinham o nome),
     * garante a linha de cada franquia do catálogo com o nome e o endereço dele, e põe cada filme do
     * banco na franquia certa (ver franquiaNoCatalogo). No fim, monta a lista do catálogo.
     */
    void sincronizarCatalogo() {
        try {
            resolverAntigas();
            TransactionTemplate transacao = new TransactionTemplate(transactionManager);
            transacao.executeWithoutResult(s -> garantirLinhas());
            Map<Long, Long> destinos = destinosDosFilmes();
            transacao.executeWithoutResult(s -> colocarFilmes(destinos));
            catalogo();
            log.info("catálogo de franquias sincronizado: {} franquias", CATALOGO.todas().size());
            calcularTotaisDeCapitulos();
            // com as linhas no lugar, as conquistas já concedidas acertam o nível (AchievementService.reclassificar)
            eventos.publishEvent(new CatalogoSincronizado());
        } catch (Exception e) {
            log.error("Falha ao sincronizar o catálogo de franquias", e);
        }
    }

    // as franquias de antes do id da coleção: uma consulta ao TMDB por franquia, uma vez só
    private void resolverAntigas() {
        List<Franchise> antigas = franchiseRepository.findByTmdbCollectionIdIsNull();
        if (antigas.isEmpty()) return;
        Semaphore vagas = new Semaphore(8);
        int[] resolvidas = {0};
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Franchise franquia : antigas) executor.submit(() -> {
                try {
                    vagas.acquire();
                    idDaColecao(franquia);
                    synchronized (resolvidas) { resolvidas[0]++; }
                } catch (Exception e) {
                    // sem filmes ou sem coleção no TMDB: fica como está
                } finally {
                    vagas.release();
                }
            });
        }
        log.info("coleção descoberta para {} de {} franquia(s) antiga(s)", resolvidas[0], antigas.size());
    }

    /**
     * Uma linha para cada franquia do catálogo: a da chave dela; senão, a de uma das coleções juntadas
     * (que passa a ser a principal); senão, uma nova. O endereço e o nome passam a ser os do catálogo:
     * quem já tinha o endereço e não é do catálogo ganha outro.
     */
    private void garantirLinhas() {
        Map<String, Franchise> linhas = new LinkedHashMap<>();
        Set<Long> usadas = new HashSet<>();
        for (Entrada entrada : CATALOGO.todas()) {
            Optional<Franchise> linha = franchiseRepository.findFirstByTmdbCollectionId(entrada.principal());
            if (linha.isEmpty() && !entrada.colecoes().isEmpty()) {
                linha = franchiseRepository.findByTmdbCollectionIdIn(entrada.colecoes()).stream().findFirst();
            }
            Franchise franquia = linha.filter(f -> !usadas.contains(f.getId())).orElse(null);
            if (franquia == null) {
                String nome = franchiseRepository.findByName(entrada.nome()).isPresent() ? entrada.nome() + " (" + entrada.slug() + ")" : entrada.nome();
                franquia = franchiseRepository.save(new Franchise(nome));
                log.info("franquia do catálogo criada: {}", entrada.slug());
            }
            if (!entrada.principal().equals(franquia.getTmdbCollectionId())) franquia.setTmdbCollectionId(entrada.principal());
            usadas.add(franquia.getId());
            linhas.put(entrada.slug(), franquia);
        }

        // os endereços em duas passadas, porque um endereço pode passar de uma linha do catálogo para
        // outra (o Homem-Aranha de Raimi deixa "homem-aranha" para a franquia toda)
        List<Franchise> mudam = new ArrayList<>();
        linhas.forEach((slug, franquia) -> {
            if (!slug.equals(franquia.getSlug())) {
                franquia.setSlug("catalogo-" + franquia.getId());
                mudam.add(franquia);
            }
        });
        franchiseRepository.saveAllAndFlush(linhas.values());
        for (Franchise franquia : mudam) {
            String slug = linhas.entrySet().stream().filter(l -> l.getValue() == franquia).findFirst().orElseThrow().getKey();
            franchiseRepository.findBySlug(slug).ifPresent(outra -> {
                outra.setSlug(MovieSlugService.livre(slug + "-colecao", franchiseRepository::existsBySlug));
                franchiseRepository.saveAndFlush(outra);
                log.info("o endereço {} passou para o catálogo; a franquia {} ficou com {}", slug, outra.getId(), outra.getSlug());
            });
            franquia.setSlug(slug);
            franchiseRepository.saveAndFlush(franquia);
        }

        for (Entrada entrada : CATALOGO.todas()) {
            Franchise franquia = linhas.get(entrada.slug());
            if (entrada.nome().equals(franquia.getName())) continue;
            Optional<Franchise> outra = franchiseRepository.findByName(entrada.nome());
            if (outra.isPresent() && !outra.get().getId().equals(franquia.getId())) {
                log.warn("o nome {} já é de outra franquia ({}): {} fica com o nome antigo", entrada.nome(), outra.get().getSlug(), entrada.slug());
                continue;
            }
            franquia.setName(entrada.nome());
            franchiseRepository.saveAndFlush(franquia);
        }
    }

    /**
     * A franquia (pela chave da linha) de cada filme do catálogo: as das coleções primeiro, depois as
     * que listam o filme como avulso, da mais específica para a mais geral (ver franquiaNoCatalogo).
     */
    private Map<Long, Long> destinosDosFilmes() {
        Map<Long, Long> destinos = new HashMap<>();
        for (Entrada entrada : CATALOGO.todas()) {
            for (Long colecao : entrada.todasAsColecoes()) {
                try {
                    colecao(colecao).getParts().forEach(p -> destinos.putIfAbsent(p.getId(), entrada.principal()));
                } catch (Exception e) {
                    log.warn("Falha ao buscar a coleção {} da franquia {}: {}", colecao, entrada.slug(), e.getMessage());
                }
            }
        }
        for (Entrada entrada : CATALOGO.todas()) {
            for (Long filme : entrada.todosOsFilmes()) {
                if (!destinos.containsKey(filme)) destinos.put(filme, franquiaNoCatalogo(null, filme));
            }
        }
        return destinos;
    }

    /**
     * Põe os filmes do banco na franquia certa quando estão sem franquia, numa que não é do catálogo
     * (a coleção juntada, Doutor Estranho) ou numa que contém a certa (o Homem de Ferro estava no
     * MCU). Os que estão noutra franquia do catálogo ficam: são de lá pela coleção.
     */
    private void colocarFilmes(Map<Long, Long> destinos) {
        if (destinos.isEmpty()) return;
        Map<Long, Franchise> linhas = new HashMap<>();
        franchiseRepository.findByTmdbCollectionIdIn(new HashSet<>(destinos.values()))
                .forEach(f -> linhas.putIfAbsent(f.getTmdbCollectionId(), f));
        List<Movie> mudados = new ArrayList<>();
        for (Movie filme : movieRepository.findByTmdbIdIn(destinos.keySet())) {
            Franchise destino = linhas.get(destinos.get(filme.getTmdbId()));
            // getId(), e não equals: a franquia do filme pode ser um proxy do Hibernate
            if (destino == null || (filme.getFranchise() != null && destino.getId().equals(filme.getFranchise().getId()))) continue;
            if (podeSair(filme.getFranchise(), destino)) {
                filme.setFranchise(destino);
                mudados.add(filme);
            }
        }
        movieRepository.saveAll(mudados);
        if (!mudados.isEmpty()) log.info("{} filme(s) colocados na franquia do catálogo", mudados.size());
    }

    private boolean podeSair(Franchise atual, Franchise destino) {
        if (atual == null) return true;
        Optional<Entrada> daAtual = CATALOGO.porPrincipal(atual.getTmdbCollectionId());
        if (daAtual.isEmpty()) return true;
        Optional<Entrada> doDestino = CATALOGO.porPrincipal(destino.getTmdbCollectionId());
        return doDestino.isPresent() && CATALOGO.ancestrais(doDestino.get()).contains(daAtual.get());
    }

    /** pelo endereço; o de uma coleção juntada a outra responde com a franquia principal (e o endereço dela) */
    public Franchise porSlug(String slug) {
        return principal(franchiseRepository.findBySlug(Objects.requireNonNullElse(slug, "").trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ResourceNotFoundException("Franquia não encontrada: " + slug)));
    }

    /**
     * A saga de uma franquia, com os filmes em ordem de lançamento (os sem data no fim). Nas do
     * catálogo, os das coleções, os avulsos e os das que são parte dela; nas outras, os da coleção.
     */
    public Saga saga(Franchise franquia) {
        franquia = principal(franquia);
        Optional<Entrada> entrada = doCatalogo(franquia);
        if (entrada.isPresent()) return sagaDoCatalogo(franquia, entrada.get());
        TmdbCollectionDetailDTO colecao = colecao(idDaColecao(franquia));
        return new Saga(franquia, colecao, ordenados(colecao.getParts()));
    }

    // a "coleção" de uma franquia do catálogo: o nome e a descrição dele, o pôster da coleção principal
    // do TMDB ou, nas montadas, o do filme mais votado
    private Saga sagaDoCatalogo(Franchise franquia, Entrada entrada) {
        List<TmdbCollectionDetailDTO.Part> proprios = partes(entrada, new HashSet<>());
        List<ParteDaSaga> dasPartes = partesDaSaga(entrada);
        List<TmdbCollectionDetailDTO.Part> todos = new ArrayList<>(proprios);
        dasPartes.forEach(p -> todos.addAll(p.filmes()));
        List<TmdbCollectionDetailDTO.Part> filmes = ordenados(todos);
        Set<Long> nucleo = entrada.partesContam() ? idsDe(filmes) : idsDe(proprios);
        TmdbCollectionDetailDTO colecao = new TmdbCollectionDetailDTO();
        colecao.setId(entrada.principal());
        colecao.setName(entrada.nome());
        colecao.setOverview(entrada.descricao());
        TmdbCollectionDetailDTO principal = null;
        if (!entrada.montada()) {
            try {
                principal = colecao(entrada.principal());
            } catch (Exception e) {
                log.warn("Falha ao buscar a coleção {} da franquia {}: {}", entrada.principal(), entrada.slug(), e.getMessage());
            }
        }
        if (principal != null && principal.getPosterPath() != null) {
            colecao.setPosterPath(principal.getPosterPath());
            colecao.setBackdropPath(principal.getBackdropPath());
        } else {
            filmes.stream().filter(f -> f.getPosterPath() != null)
                    .max(Comparator.comparingInt(TmdbCollectionDetailDTO.Part::getVoteCount))
                    .ifPresent(f -> {
                        colecao.setPosterPath(f.getPosterPath());
                        colecao.setBackdropPath(f.getBackdropPath());
                    });
        }
        colecao.setParts(filmes);
        return new Saga(franquia, colecao, filmes, nucleo, dasPartes);
    }

    // os filmes de uma franquia do catálogo (fora os das partes) e os das que são parte dela, inteiros
    private List<TmdbCollectionDetailDTO.Part> partes(Entrada entrada, Set<String> visitadas) {
        if (!visitadas.add(entrada.slug())) return List.of();
        List<TmdbCollectionDetailDTO.Part> partes = new ArrayList<>(filmesDe(entrada.slug(), entrada.colecoes(), entrada.filmes()));
        for (Entrada filha : CATALOGO.filhas(entrada)) {
            partes.addAll(partes(filha, visitadas));
            partesDaSaga(filha).forEach(p -> partes.addAll(p.filmes()));
        }
        return partes;
    }

    // as partes da franquia, cada uma com os filmes dela e o pôster da coleção (o da relíquia)
    private List<ParteDaSaga> partesDaSaga(Entrada entrada) {
        List<ParteDaSaga> partes = new ArrayList<>();
        for (CatalogoDeFranquias.Parte parte : entrada.partes()) {
            String poster = null;
            try {
                poster = colecao(parte.chave()).getPosterPath();
            } catch (Exception e) {
                log.warn("Falha ao buscar a coleção {} da parte {}: {}", parte.chave(), parte.slug(), e.getMessage());
            }
            partes.add(new ParteDaSaga(parte.slug(), parte.chave(), parte.nome(), poster,
                    ordenados(filmesDe(parte.slug(), parte.colecoes(), parte.filmes()))));
        }
        return partes;
    }

    // os filmes das coleções e os avulsos, em paralelo; uma coleção ou um filme que falha no TMDB fica
    // de fora e a saga segue com o resto
    private List<TmdbCollectionDetailDTO.Part> filmesDe(String quem, List<Long> colecoes, List<Long> avulsos) {
        List<TmdbCollectionDetailDTO.Part> partes = Collections.synchronizedList(new ArrayList<>());
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Long colecao : colecoes) executor.submit(() -> {
                try {
                    partes.addAll(colecao(colecao).getParts());
                } catch (Exception e) {
                    log.warn("Falha ao buscar a coleção {} da franquia {}: {}", colecao, quem, e.getMessage());
                }
            });
            for (Long filme : avulsos) executor.submit(() -> {
                try {
                    partes.add(filmeAvulso(filme));
                } catch (Exception e) {
                    log.warn("Falha ao buscar o filme {} da franquia {}: {}", filme, quem, e.getMessage());
                }
            });
        }
        return new ArrayList<>(partes);
    }

    // sem repetidos nem adultos, em ordem de lançamento (os sem data no fim)
    private static List<TmdbCollectionDetailDTO.Part> ordenados(List<TmdbCollectionDetailDTO.Part> partes) {
        Map<Long, TmdbCollectionDetailDTO.Part> filmes = new LinkedHashMap<>();
        for (TmdbCollectionDetailDTO.Part parte : partes) {
            if (!parte.isAdult() && parte.getId() != null) filmes.putIfAbsent(parte.getId(), parte);
        }
        List<TmdbCollectionDetailDTO.Part> ordenados = new ArrayList<>(filmes.values());
        ordenados.sort(Comparator.comparing(TmdbCollectionDetailDTO.Part::getReleaseDate,
                Comparator.nullsLast(Comparator.naturalOrder())));
        return ordenados;
    }

    private record AvulsoEmCache(TmdbCollectionDetailDTO.Part filme, Instant em) {}
    private final Map<Long, AvulsoEmCache> cacheAvulso = CacheLimitado.novo(VALIDADE_COLECAO);

    // o filme avulso como se fosse da coleção: os mesmos campos que a página usa
    private TmdbCollectionDetailDTO.Part filmeAvulso(Long tmdbId) {
        AvulsoEmCache emCache = cacheAvulso.get(tmdbId);
        if (emCache != null && emCache.em().plus(VALIDADE_COLECAO).isAfter(Instant.now())) return emCache.filme();
        TmdbMovieDetailDTO detalhe = tmdbClient.buscarDetalhes(tmdbId);
        if (detalhe == null || detalhe.getId() == null) throw new ResourceNotFoundException("Filme não encontrado no TMDB. Id: " + tmdbId);
        TmdbCollectionDetailDTO.Part filme = new TmdbCollectionDetailDTO.Part();
        filme.setId(detalhe.getId());
        filme.setTitle(detalhe.getTitle());
        filme.setAdult(detalhe.isAdult());
        filme.setReleaseDate(detalhe.getReleaseDate());
        filme.setPosterPath(detalhe.getPosterPath());
        filme.setBackdropPath(detalhe.getBackdropPath());
        filme.setVoteAverage(detalhe.getVoteAverage());
        filme.setVoteCount(detalhe.getVoteCount());
        cacheAvulso.put(tmdbId, new AvulsoEmCache(filme, Instant.now()));
        return filme;
    }

    /**
     * Todas as franquias em que o filme conta: a dele e, no catálogo, as que o listam como avulso e as
     * que contêm essas (Homem de Ferro → MCU; Raimi → Homem-Aranha). Para conferir as conquistas.
     */
    public List<Franchise> todasDoFilme(Long movieId) {
        Movie filme = movieRepository.findById(movieId).orElse(null);
        if (filme == null) return List.of();
        List<Franchise> franquias = new ArrayList<>();
        Set<Entrada> entradas = new LinkedHashSet<>();
        if (filme.getFranchise() != null) {
            Franchise propria = principal(filme.getFranchise());
            franquias.add(propria);
            doCatalogo(propria).ifPresent(entradas::add);
        }
        entradas.addAll(CATALOGO.comFilmeAvulso(filme.getTmdbId()));
        Set<Long> chaves = new LinkedHashSet<>();
        for (Entrada entrada : entradas) {
            chaves.add(entrada.principal());
            CATALOGO.ancestrais(entrada).forEach(a -> chaves.add(a.principal()));
        }
        franquias.forEach(f -> chaves.remove(f.getTmdbCollectionId()));
        if (!chaves.isEmpty()) franquias.addAll(franchiseRepository.findByTmdbCollectionIdIn(chaves));
        return franquias;
    }

    /**
     * As franquias que já existiam só têm o nome: a coleção sai dos detalhes de um filme dela no
     * TMDB, uma vez só, e fica guardada.
     */
    public Long idDaColecao(Franchise franquia) {
        if (franquia.getTmdbCollectionId() != null) return franquia.getTmdbCollectionId();
        Movie filme = movieRepository.findFirstByFranchiseAndTmdbIdIsNotNull(franquia)
                .orElseThrow(() -> new ResourceNotFoundException("Franquia sem filmes: " + franquia.getName()));
        TmdbMovieDetailDTO detalhe = tmdbClient.buscarDetalhes(filme.getTmdbId());
        TmdbCollectionDTO colecao = detalhe == null ? null : detalhe.getBelongsToCollection();
        if (colecao == null || colecao.getId() == null) {
            throw new ResourceNotFoundException("O TMDB não tem mais a coleção da franquia: " + franquia.getName());
        }
        franquia.setTmdbCollectionId(colecao.getId());
        franchiseRepository.save(franquia);
        return colecao.getId();
    }

    private TmdbCollectionDetailDTO colecao(Long id) {
        ColecaoEmCache emCache = cacheColecao.get(id);
        if (emCache != null && emCache.em().plus(VALIDADE_COLECAO).isAfter(Instant.now())) return emCache.colecao();
        TmdbCollectionDetailDTO colecao = tmdbClient.buscarColecao(id);
        if (colecao == null || colecao.getId() == null) throw new ResourceNotFoundException("Coleção não encontrada no TMDB. Id: " + id);
        cacheColecao.put(id, new ColecaoEmCache(colecao, Instant.now()));
        return colecao;
    }

    /**
     * Séries da franquia. As coleções do TMDB só têm filmes, então elas vêm da busca de séries pelo
     * nome da coleção: entram as que se chamam "Franquia: ..." ("Duna: A Profecia", "Alien: Earth"),
     * fora reality, talk show, jornal e documentário, mais as que o catálogo lista (Andor, The
     * Mandalorian). As montadas (MCU, DCU) ficam só com as da lista. Não contam no progresso nem na
     * conquista.
     */
    public List<SerieDaFranquia> series(Franchise franquia) {
        franquia = principal(franquia);
        SeriesEmCache emCache = cacheSeries.get(franquia.getId());
        if (emCache != null && emCache.em().plus(VALIDADE_COLECAO).isAfter(Instant.now())) return emCache.series();

        Entrada entrada = doCatalogo(franquia).orElse(null);
        Map<Long, SerieDaFranquia> series = new LinkedHashMap<>();
        if (entrada == null || !entrada.montada()) {
            String nome = entrada == null ? nomeDeExibicao(franquia.getName()) : nomeDeExibicao(colecao(entrada.principal()).getName());
            for (TmdbTvSummaryDTO serie : tmdbClient.pesquisarSeries(nome).getResults()) {
                if (serie.getId() == null || serie.getPosterPath() == null || !pertenceAFranquia(serie.getName(), nome)) continue;
                if (serie.getGenreIds().stream().anyMatch(GENEROS_FORA_DAS_SERIES::contains)) continue;
                series.put(serie.getId(), new SerieDaFranquia(serie.getId(), serie.getName(), serie.getFirstAirDate(), serie.getPosterPath()));
            }
        }
        List<Long> daLista = entrada == null ? List.of() : entrada.series();
        Map<Long, SerieDaFranquia> achadas = new ConcurrentHashMap<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Long tmdbId : daLista) {
                if (series.containsKey(tmdbId)) continue;
                executor.submit(() -> {
                    try {
                        TmdbTvDetailDTO serie = tmdbClient.buscarSerieSemElenco(tmdbId);
                        if (serie != null) achadas.put(tmdbId, new SerieDaFranquia(tmdbId, serie.getName(), serie.getFirstAirDate(), serie.getPosterPath()));
                    } catch (Exception e) {
                        log.warn("Falha ao buscar a série {} da franquia {}: {}", tmdbId, entrada.slug(), e.getMessage());
                    }
                });
            }
        }
        series.putAll(achadas);
        List<SerieDaFranquia> ordenadas = new ArrayList<>(series.values());
        ordenadas.sort(Comparator.comparing(SerieDaFranquia::estreia, Comparator.nullsLast(Comparator.naturalOrder())));
        cacheSeries.put(franquia.getId(), new SeriesEmCache(List.copyOf(ordenadas), Instant.now()));
        return ordenadas;
    }

    public record SerieDaFranquia(Long tmdbId, String nome, String estreia, String posterPath) {
        public SerieDaFranquia {
            if (estreia != null && estreia.isEmpty()) estreia = null;
        }
    }

    private record SeriesEmCache(List<SerieDaFranquia> series, Instant em) {}
    private final Map<Long, SeriesEmCache> cacheSeries = CacheLimitado.novo(VALIDADE_COLECAO);

    // gêneros de TV do TMDB que são programas, e não séries: Talk, News, Reality e Documentary
    private static final Set<Integer> GENEROS_FORA_DAS_SERIES = Set.of(10767, 10763, 10764, 99);

    /**
     * "Duna: A Profecia" é de "Duna"; "Velozes e Furiosos: Espiões do Asfalto" é de "Velozes & Furiosos".
     * Só o nome igual não basta: série com o nome da franquia costuma ser outra adaptação, sem
     * ligação com os filmes (a minissérie "Duna" de 2000, a série "Harry Potter" da HBO).
     */
    static boolean pertenceAFranquia(String serie, String franquia) {
        String s = paraComparar(serie);
        String f = paraComparar(franquia);
        if (f.isEmpty()) return false;
        return s.startsWith(f + ":") || s.startsWith(f + " -") || s.startsWith(f + " –")
                // "Blade Runner 2099": um ano depois do nome (um número qualquer pegaria o anime "Alien 9")
                || s.matches(Pattern.quote(f) + " \\d{4}\\b.*");
    }

    private static String paraComparar(String texto) {
        return Normalizer.normalize(Objects.requireNonNullElse(texto, ""), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replace("&", " e ")
                .replaceAll("\\s+", " ")
                .replace(" :", ":")
                .trim();
    }

    private static final int MAX_RESULTADOS = 3;
    private static final int MAX_RESULTADOS_BUSCA = 30;
    private static final int TERMO_MIN = 2;
    // candidatas que o banco devolve para a nota final escolher as melhores
    private static final int CANDIDATAS = 10;

    /**
     * Franquias pelo nome, sem acento nem caixa e tolerando erro de digitação (V7): primeiro a de nome
     * igual ("james bond"), depois as que começam com o termo, depois as que o têm como palavras inteiras
     * (ver Relevancia). A busca global usa as candidatas e a nota direto.
     */
    public List<FranchiseSummaryDTO> pesquisar(String termo) {
        return pesquisar(termo, null, null);
    }

    public List<FranchiseSummaryDTO> pesquisar(String termo, Integer limite, String categoria) {
        int max = limite == null ? MAX_RESULTADOS : Math.clamp(limite, 1, MAX_RESULTADOS_BUSCA);
        CatalogoDeFranquias.Categoria filtroCategoria = parseCategoria(categoria);
        if (categoria != null && !categoria.isBlank() && filtroCategoria == null) return List.of();

        record Achada(Franchise franquia, double nota, boolean saga) {}
        List<Achada> achadas = new ArrayList<>();
        for (Franchise franquia : candidatas(termo, Math.max(CANDIDATAS, max * 2))) {
            if (filtroCategoria != null && doCatalogo(franquia).map(Entrada::categoria).orElse(null) != filtroCategoria) {
                continue;
            }
            double nota = relevancia(termo, franquia);
            if (nota >= Relevancia.MINIMA) {
                achadas.add(new Achada(franquia, nota, tipoNoCatalogo(franquia) == CatalogoDeFranquias.Tipo.SAGA));
            }
        }
        achadas.sort(Comparator.comparingDouble(Achada::nota).reversed()
                .thenComparing(Achada::saga)
                .thenComparingInt(a -> nomeDeExibicao(a.franquia().getName()).length()));

        List<Franchise> escolhidas = achadas.stream().limit(max).map(Achada::franquia).toList();
        if (escolhidas.isEmpty()) return List.of();

        // resumos em paralelo (coleções já ficam em cache) preservando a ordem por relevância
        Map<Long, FranchiseSummaryDTO> resumos = new ConcurrentHashMap<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Franchise franquia : escolhidas) {
                executor.submit(() -> resumos.put(franquia.getId(), resumo(franquia)));
            }
        }
        return escolhidas.stream().map(f -> resumos.get(f.getId())).filter(Objects::nonNull).toList();
    }

    private static CatalogoDeFranquias.Categoria parseCategoria(String categoria) {
        if (categoria == null || categoria.isBlank()) return null;
        try {
            return CatalogoDeFranquias.Categoria.valueOf(categoria.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * As franquias do catálogo cujo nome (o do banco, o do catálogo ou o original) contém o termo ou
     * se parece com ele, sem nota (ver Relevancia). As outras não aparecem na busca: toda coleção do
     * TMDB vira franquia, até a de um filme só.
     */
    public List<Franchise> candidatas(String termo) {
        return candidatas(termo, CANDIDATAS);
    }

    private List<Franchise> candidatas(String termo, int limiteBanco) {
        if (paraComparar(termo).length() < TERMO_MIN) return List.of();
        Map<Long, Franchise> candidatas = new LinkedHashMap<>();
        franchiseRepository.buscarPorNome(termo.trim(), limiteBanco).stream()
                .filter(this::catalogada)
                .forEach(f -> candidatas.put(f.getId(), f));
        // "fast and furious", "ghostbusters": o nome original e os apelidos ("thor" → MCU) só o catálogo tem
        Set<Long> pelosNomes = new HashSet<>();
        for (Entrada entrada : CATALOGO.todas()) {
            if (Relevancia.pontuar(termo, entrada.nomesNaBusca()) >= Relevancia.MINIMA) pelosNomes.add(entrada.principal());
        }
        if (!pelosNomes.isEmpty()) {
            franchiseRepository.findByTmdbCollectionIdIn(pelosNomes).forEach(f -> candidatas.putIfAbsent(f.getId(), f));
        }
        return List.copyOf(candidatas.values());
    }

    // apelidos ("Logan" → X-Men, "Thor" → MCU) acham a franquia, mas ficam abaixo de um filme com o nome exato
    static final double LIMITE_APELIDO = 0.92;

    /** a nota pelo nome que a página mostra ("Toy Story", sem o "Coleção" do TMDB) e pelos do catálogo (original e apelidos) */
    public static double relevancia(String termo, Franchise franquia) {
        Optional<Entrada> entrada = CATALOGO.porPrincipal(franquia.getTmdbCollectionId());
        String exibicao = nomeDeExibicao(franquia.getName());
        if (entrada.isEmpty()) return Relevancia.pontuar(termo, exibicao);
        Entrada e = entrada.get();
        double primaria = Relevancia.pontuar(termo, e.nome(), e.nomeOriginal(), exibicao);
        if (e.apelidos().isEmpty()) return primaria;
        double apelido = Math.min(Relevancia.pontuar(termo, e.apelidos()), LIMITE_APELIDO);
        return Math.max(primaria, apelido);
    }

    /** o tipo da franquia no catálogo (UNIVERSO, FRANQUIA, SAGA), ou nulo fora dele */
    public static CatalogoDeFranquias.Tipo tipoNoCatalogo(Franchise franquia) {
        return CATALOGO.porPrincipal(franquia.getTmdbCollectionId()).map(Entrada::tipo).orElse(null);
    }

    /** a franquia como aparece nos resultados: pôster da coleção, quantos filmes e de quando a quando */
    public FranchiseSummaryDTO resumo(Franchise franquia) {
        String nome = nomeDeExibicao(franquia.getName());
        String tipo = doCatalogo(principal(franquia)).map(e -> e.tipo().name()).orElse(null);
        try {
            Saga saga = saga(franquia);
            List<Integer> anos = saga.filmes().stream().map(TmdbCollectionDetailDTO.Part::getReleaseDate)
                    .filter(Objects::nonNull).map(d -> Integer.valueOf(d.substring(0, 4))).toList();
            return new FranchiseSummaryDTO(saga.franquia().getSlug(), saga.nome(), saga.colecao().getPosterPath(),
                    saga.colecao().getBackdropPath(), saga.filmes().size(),
                    anos.isEmpty() ? null : anos.getFirst(), anos.isEmpty() ? null : anos.getLast(), tipo);
        } catch (Exception e) {
            // sem a coleção, a franquia aparece só com o nome
            return new FranchiseSummaryDTO(franquia.getSlug(), nome, null, null, null, null, null, tipo);
        }
    }

    // a lista do catálogo é pesada de montar (todas as coleções): fica pronta por algumas horas; se
    // alguma franquia falhou no TMDB, só por alguns minutos
    private static final Duration VALIDADE_CATALOGO_INCOMPLETO = Duration.ofMinutes(5);
    private record CatalogoEmCache(List<FranchiseCatalogItemDTO> itens, Instant valeAte) {}
    private volatile CatalogoEmCache cacheCatalogo;
    // ReentrantLock e não synchronized: montar o catálogo espera as virtual threads do executor, e
    // um synchronized esperando prende a thread do sistema que as rodaria. Com 1 vCPU no servidor
    // só existe uma, e a API inteira travou (nenhuma requisição andava, nem o /health)
    private final ReentrantLock montagemCatalogo = new ReentrantLock();

    /** GET /franchises: as franquias do catálogo, na ordem do arquivo */
    public List<FranchiseCatalogItemDTO> catalogo() {
        CatalogoEmCache emCache = cacheCatalogo;
        if (emCache != null && emCache.valeAte().isAfter(Instant.now())) return emCache.itens();
        // a primeira requisição monta; as que chegarem juntas esperam e usam a mesma lista
        montagemCatalogo.lock();
        try {
            emCache = cacheCatalogo;
            if (emCache != null && emCache.valeAte().isAfter(Instant.now())) return emCache.itens();
            return montarCatalogo();
        } finally {
            montagemCatalogo.unlock();
        }
    }

    private List<FranchiseCatalogItemDTO> montarCatalogo() {
        Map<Long, Franchise> linhas = new HashMap<>();
        franchiseRepository.findByTmdbCollectionIdIn(CATALOGO.todas().stream().map(Entrada::principal).toList())
                .forEach(f -> linhas.putIfAbsent(f.getTmdbCollectionId(), f));
        // poucas de cada vez: cada uma já consulta o TMDB em paralelo por dentro
        Map<String, FranchiseSummaryDTO> resumos = new ConcurrentHashMap<>();
        Semaphore vagas = new Semaphore(6);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Entrada entrada : CATALOGO.todas()) {
                Franchise franquia = linhas.get(entrada.principal());
                if (franquia != null) executor.submit(() -> {
                    vagas.acquireUninterruptibly();
                    try {
                        resumos.put(entrada.slug(), resumo(franquia));
                    } finally {
                        vagas.release();
                    }
                });
            }
        }
        List<FranchiseCatalogItemDTO> itens = new ArrayList<>();
        boolean completo = true;
        for (Entrada entrada : CATALOGO.todas()) {
            Franchise franquia = linhas.get(entrada.principal());
            FranchiseSummaryDTO resumo = resumos.get(entrada.slug());
            if (franquia == null || resumo == null) {
                // ainda sem linha: a sincronização da subida não terminou
                completo = false;
                continue;
            }
            if (resumo.films() == null) completo = false;
            List<String> pais = CATALOGO.vizinhas(entrada).stream()
                    .filter(v -> v.vinculo() == CatalogoDeFranquias.Vinculo.PART_OF)
                    .map(v -> v.franquia().slug()).toList();
            itens.add(new FranchiseCatalogItemDTO(franquia.getSlug(), entrada.nome(), entrada.nomeOriginal(),
                    entrada.apelidos(), entrada.tipo().name(), entrada.origem().name(), entrada.categoria().name(), entrada.estudio(),
                    entrada.generos(), pais, resumo.posterPath(), resumo.backdropPath(), resumo.films(),
                    resumo.firstYear(), resumo.lastYear()));
        }
        Duration validade = completo ? VALIDADE_COLECAO : VALIDADE_CATALOGO_INCOMPLETO;
        cacheCatalogo = new CatalogoEmCache(List.copyOf(itens), Instant.now().plus(validade));
        return cacheCatalogo.itens();
    }

    /** a página: os filmes da saga, com o id local dos que já estão no banco e a nota no Nitrate */
    public FranchiseDTO detalhe(String slug) {
        Saga saga = saga(porSlug(slug));
        Set<Long> tmdbIds = saga.tmdbIds();
        Map<Long, Movie> locais = new HashMap<>();
        Map<Long, Object[]> medias = new HashMap<>();
        if (!tmdbIds.isEmpty()) {
            movieRepository.findByTmdbIdIn(tmdbIds).forEach(m -> locais.put(m.getTmdbId(), m));
            reviewRepository.findMediasPorTmdbId(tmdbIds).forEach(l -> medias.put((Long) l[0], l));
        }

        List<FranchiseDTO.Film> filmes = new ArrayList<>();
        for (TmdbCollectionDetailDTO.Part parte : saga.filmes()) {
            Movie local = locais.get(parte.getId());
            Object[] media = medias.get(parte.getId());
            String data = parte.getReleaseDate();
            filmes.add(new FranchiseDTO.Film(
                    local == null ? null : local.getId(),
                    local == null ? null : local.getSlug(),
                    parte.getId(),
                    parte.getTitle(),
                    data != null && data.length() >= 4 ? Integer.valueOf(data.substring(0, 4)) : null,
                    data,
                    parte.getPosterPath(),
                    parte.getVoteCount() >= VOTOS_MINIMOS_TMDB ? parte.getVoteAverage() : null,
                    media == null ? null : (Double) media[1],
                    media == null ? 0 : (Long) media[2],
                    foraDaSerie(parte.getId()),
                    !saga.nucleo().contains(parte.getId())));
        }
        TmdbCollectionDetailDTO colecao = saga.colecao();
        List<FranchiseDTO.Show> series = seriesDaPagina(saga.franquia());
        Set<Long> seriesIds = new HashSet<>();
        series.forEach(s -> seriesIds.add(s.tmdbId()));
        List<FranchiseDTO.Chronology> cronologia = cronologia(colecao.getId(), tmdbIds, seriesIds).stream()
                .map(t -> new FranchiseDTO.Chronology(t.serie() ? "SERIES" : "MOVIE", t.tmdbId()))
                .toList();
        Entrada entrada = doCatalogo(saga.franquia()).orElse(null);
        FranchiseDTO.Catalog ficha = entrada == null ? null : new FranchiseDTO.Catalog(entrada.tipo().name(),
                entrada.origem().name(), entrada.categoria().name(), entrada.nomeOriginal(), entrada.estudio(), entrada.generos());
        return new FranchiseDTO(saga.franquia().getSlug(), saga.nome(), colecao.getId(), colecao.getOverview(),
                colecao.getPosterPath(), colecao.getBackdropPath(), filmes, series, erasDaPagina(saga), cronologia,
                ficha, entrada == null ? List.of() : relacoes(entrada),
                saga.partes().stream().map(p -> new FranchiseDTO.Part(p.slug(), p.nome(), List.copyOf(p.tmdbIds()))).toList());
    }

    // as franquias ligadas a esta, com o pôster e os anos de cada uma (o TMDB tem cache), em paralelo
    private List<FranchiseDTO.Relation> relacoes(Entrada entrada) {
        List<CatalogoDeFranquias.Vizinha> vizinhas = CATALOGO.vizinhas(entrada);
        if (vizinhas.isEmpty()) return List.of();
        Map<Long, Franchise> linhas = new HashMap<>();
        franchiseRepository.findByTmdbCollectionIdIn(vizinhas.stream().map(v -> v.franquia().principal()).toList())
                .forEach(f -> linhas.putIfAbsent(f.getTmdbCollectionId(), f));
        Map<String, FranchiseSummaryDTO> resumos = new ConcurrentHashMap<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (CatalogoDeFranquias.Vizinha vizinha : vizinhas) {
                Franchise linha = linhas.get(vizinha.franquia().principal());
                if (linha != null) executor.submit(() -> resumos.put(vizinha.franquia().slug(), resumo(linha)));
            }
        }
        List<FranchiseDTO.Relation> relacoes = new ArrayList<>();
        for (CatalogoDeFranquias.Vizinha vizinha : vizinhas) {
            FranchiseSummaryDTO resumo = resumos.get(vizinha.franquia().slug());
            if (resumo != null) relacoes.add(new FranchiseDTO.Relation(vizinha.vinculo().name(), resumo));
        }
        return relacoes;
    }

    private List<FranchiseDTO.Era> erasDaPagina(Saga saga) {
        List<FranchiseDTO.Era> eras = new ArrayList<>();
        for (Eras.Era era : eras(saga)) {
            Eras.Ator ator = era.ator();
            eras.add(ator == null
                    ? new FranchiseDTO.Era(null, null, null, null, null, era.filmes())
                    : new FranchiseDTO.Era(ator.tmdbId(), ator.nome(), personSlugService.slug(ator.tmdbId(), ator.nome()),
                            ator.fotoPath(), ator.personagem(), era.filmes()));
        }
        return eras;
    }

    // uma falha na busca de séries não derruba a página: ela fica só com os filmes
    private List<FranchiseDTO.Show> seriesDaPagina(Franchise franquia) {
        List<SerieDaFranquia> series;
        try {
            series = series(franquia);
        } catch (Exception e) {
            log.warn("Falha ao buscar as séries da franquia {}: {}", franquia.getSlug(), e.getMessage());
            return List.of();
        }
        if (series.isEmpty()) return List.of();
        Set<Long> tmdbIds = new LinkedHashSet<>();
        series.forEach(s -> tmdbIds.add(s.tmdbId()));
        Map<Long, Series> locais = new HashMap<>();
        seriesRepository.findByTmdbIdIn(tmdbIds).forEach(s -> locais.put(s.getTmdbId(), s));
        Map<Long, Object[]> medias = new HashMap<>();
        seriesReviewRepository.findMediasPorTmdbId(tmdbIds).forEach(l -> medias.put((Long) l[0], l));

        List<FranchiseDTO.Show> shows = new ArrayList<>();
        for (SerieDaFranquia serie : series) {
            Series local = locais.get(serie.tmdbId());
            Object[] media = medias.get(serie.tmdbId());
            String estreia = serie.estreia();
            shows.add(new FranchiseDTO.Show(
                    local == null ? null : local.getId(),
                    local == null ? null : local.getSlug(),
                    serie.tmdbId(),
                    serie.nome(),
                    estreia != null && estreia.length() >= 4 ? Integer.valueOf(estreia.substring(0, 4)) : null,
                    serie.posterPath(),
                    media == null ? null : (Double) media[1],
                    media == null ? 0 : (Long) media[2]));
        }
        return shows;
    }
}

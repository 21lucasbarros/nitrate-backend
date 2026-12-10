package com.lucasbarros.nitrate.services;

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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Franquias (as coleções do TMDB: "Toy Story: Coleção"). No banco fica só o nome, o endereço e o
 * id da coleção; os filmes vêm do TMDB, com todos os da saga, inclusive os que ainda não estão no
 * Nitrate e os anunciados. Na subida, preenche o endereço das franquias que ainda não têm.
 */
@Service
public class FranchiseService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(FranchiseService.class);
    private static final int TAMANHO_MAX = 100;
    // abaixo disso a média do TMDB é ruído (um ou dois votos), como na filmografia das pessoas
    private static final int VOTOS_MINIMOS_TMDB = 5;

    // a lista de filmes de uma saga muda pouco (um anúncio, uma data): uma consulta a cada poucas horas
    private static final Duration VALIDADE_COLECAO = Duration.ofHours(6);
    private final Map<Long, ColecaoEmCache> cacheColecao = new ConcurrentHashMap<>();

    private record ColecaoEmCache(TmdbCollectionDetailDTO colecao, Instant em) {}

    // o TMDB põe "Coleção" no nome de toda saga ("Toy Story: Coleção", "Duna - Coleção", "Alien Collection")
    private static final Pattern SUFIXO_COLECAO = Pattern.compile(
            "\\s*(?:[:\\-–(]\\s*)?\\b(?:Cole[cç][aã]o|Collection)\\)?\\s*$", Pattern.CASE_INSENSITIVE);

    @Autowired private FranchiseRepository franchiseRepository;
    @Autowired private MovieRepository movieRepository;
    @Autowired private ReviewRepository reviewRepository;
    @Autowired private TmdbClient tmdbClient;
    @Autowired private SeriesRepository seriesRepository;
    @Autowired private SeriesReviewRepository seriesReviewRepository;
    @Autowired private PersonSlugService personSlugService;

    /** a saga com os filmes como a página mostra (e como a conquista conta) */
    public record Saga(Franchise franquia, TmdbCollectionDetailDTO colecao, List<TmdbCollectionDetailDTO.Part> filmes) {

        /** só os já lançados (filme anunciado não dá para ter visto) e da série oficial */
        public Set<Long> lancados() {
            String hoje = LocalDate.now().toString();
            Set<Long> ids = new LinkedHashSet<>();
            for (TmdbCollectionDetailDTO.Part filme : filmes) {
                String data = filme.getReleaseDate();
                if (data != null && data.compareTo(hoje) <= 0 && !foraDaSerie(filme.getId())) ids.add(filme.getId());
            }
            return ids;
        }

        public Set<Long> tmdbIds() {
            Set<Long> ids = new LinkedHashSet<>();
            filmes.forEach(f -> ids.add(f.getId()));
            return ids;
        }

        public String nome() { return nomeDeExibicao(franquia.getName()); }
    }

    // filmes que o TMDB põe na coleção mas não são da série oficial: aparecem na página, marcados,
    // e não contam no progresso nem nas conquistas. 36670: "Nunca Mais Outra Vez" (007, 1983)
    private static final Set<Long> FORA_DA_SERIE = Set.of(36670L);

    public static boolean foraDaSerie(Long tmdbId) {
        return FORA_DA_SERIE.contains(tmdbId);
    }

    /**
     * Sagas que o TMDB divide em mais de uma coleção: a principal soma os filmes das outras (na página,
     * no progresso e na relíquia, que continua sendo a da principal), e as franquias das outras viram
     * endereços dela. 8091 Alien ← 135416 Prometheus e 1434946 Alien: Romulus; 399 Predador ← 115762
     * Alien vs. Predador
     */
    private static final Map<Long, List<Long>> COLECOES_JUNTAS = Map.of(
            8091L, List.of(135416L, 1434946L),
            399L, List.of(115762L));

    /** a coleção principal de uma que foi juntada a outra (Prometheus → Alien); nulo se não foi */
    public static Long colecaoPrincipal(Long colecao) {
        if (colecao == null) return null;
        for (Map.Entry<Long, List<Long>> juntas : COLECOES_JUNTAS.entrySet()) {
            if (juntas.getValue().contains(colecao)) return juntas.getKey();
        }
        return null;
    }

    /**
     * Filmes que o TMDB deixa fora de qualquer coleção, mas são da saga: entram nela como os das
     * coleções juntadas (e contam na relíquia). 10 Star Wars ← 330459 Rogue One e 348350 Han Solo
     */
    private static final Map<Long, List<Long>> FILMES_JUNTOS = Map.of(10L, List.of(330459L, 348350L));

    /** a coleção de um filme avulso juntado a uma saga (Rogue One → Star Wars); nulo se não foi */
    public static Long colecaoDoFilmeAvulso(Long tmdbId) {
        if (tmdbId == null) return null;
        for (Map.Entry<Long, List<Long>> juntos : FILMES_JUNTOS.entrySet()) {
            if (juntos.getValue().contains(tmdbId)) return juntos.getKey();
        }
        return null;
    }

    private record AvulsoEmCache(TmdbCollectionDetailDTO.Part filme, Instant em) {}
    private final Map<Long, AvulsoEmCache> cacheAvulso = new ConcurrentHashMap<>();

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
        CacheLimitado.guardar(cacheAvulso, tmdbId, new AvulsoEmCache(filme, Instant.now()));
        return filme;
    }

    /**
     * Franquias montadas à mão, porque o TMDB não tem a coleção: o MCU (que ele separa em dezenas de
     * sub-coleções) e o DCU do James Gunn. Os filmes e as séries são listados aqui; a ordem da
     * história fica em CRONOLOGIA, como nas coleções. Os ids são sintéticos, fora da faixa do TMDB,
     * e ficam na coluna da coleção para a relíquia e os endereços funcionarem igual.
     */
    private record Montada(String nome, String slug, String sinopse, List<Long> filmes, List<Long> series) {}

    private static final long MCU = 9_000_000_001L;
    private static final long DCU = 9_000_000_002L;

    private static final Map<Long, Montada> MONTADAS = Map.of(
            MCU, new Montada("Universo Cinematográfico Marvel", "mcu",
                    "Os filmes e as séries do Marvel Studios, da Saga do Infinito à do Multiverso.",
                    List.of(1726L, 1724L, 10138L, 10195L, 1771L, 24428L, 68721L, 76338L, 100402L, 118340L,
                            99861L, 102899L, 271110L, 284052L, 283995L, 315635L, 284053L, 284054L, 299536L,
                            363088L, 299537L, 299534L, 429617L, 497698L, 566525L, 524434L, 634649L, 453395L,
                            616037L, 505642L, 640146L, 447365L, 609681L, 533535L, 822119L, 986056L, 617126L,
                            1003596L, 1003598L, 969681L),
                    List.of(85271L, 88396L, 84958L, 91363L, 88329L, 92749L, 92782L, 92783L, 114472L, 122226L,
                            138501L, 202555L, 114471L, 138503L, 138505L, 213375L)),
            DCU, new Montada("Universo DC (DCU)", "dcu",
                    "O universo de James Gunn e Peter Safran, a partir de Comando das Criaturas.",
                    List.of(1061474L, 1081003L, 1400940L, 1523140L),
                    List.of(219543L, 110492L, 95350L)));

    // coleções do TMDB que a franquia montada já engloba: "Superman (DCU)" vira o DCU
    private static final Map<Long, Long> COLECOES_EM_MONTADAS = Map.of(1540907L, DCU);

    /** a franquia montada de uma coleção que ela já engloba (Superman (DCU) → DCU); nulo se não */
    public static Long montadaDaColecao(Long colecao) {
        return colecao == null ? null : COLECOES_EM_MONTADAS.get(colecao);
    }

    /** a franquia montada de um filme; nulo se ele não é de nenhuma */
    public static Long montadaDoFilme(Long tmdbId) {
        if (tmdbId == null) return null;
        for (Map.Entry<Long, Montada> montada : MONTADAS.entrySet()) {
            if (montada.getValue().filmes().contains(tmdbId)) return montada.getKey();
        }
        return null;
    }

    /** a franquia que responde por esta: a da coleção principal, se esta foi juntada a ela */
    public Franchise principal(Franchise franquia) {
        Long principal = colecaoPrincipal(franquia.getTmdbCollectionId());
        if (principal == null) principal = montadaDaColecao(franquia.getTmdbCollectionId());
        if (principal == null) return franquia;
        return franchiseRepository.findFirstByTmdbCollectionId(principal).orElse(franquia);
    }

    /** um título na ordem da história: filme ou série (os ids do TMDB de um e de outro se repetem) */
    public record NaHistoria(boolean serie, Long tmdbId) {}

    private static NaHistoria filme(long tmdbId) { return new NaHistoria(false, tmdbId); }
    private static NaHistoria serie(long tmdbId) { return new NaHistoria(true, tmdbId); }

    /**
     * A ordem da história, pela coleção principal, quando ela é outra que a de lançamento. Entram os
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
            // Comando das Criaturas abre o universo; Pacificador T2 logo depois do Superman
            DCU, List.of(serie(219543), filme(1061474), serie(110492), filme(1081003), filme(1400940),
                    serie(95350), filme(1523140)));

    /** a ordem da história dos títulos que estão na página; vazia se a franquia não tem uma */
    static List<NaHistoria> cronologia(Long colecao, Set<Long> filmes, Set<Long> series) {
        return CRONOLOGIA.getOrDefault(colecao, List.of()).stream()
                .filter(t -> (t.serie() ? series : filmes).contains(t.tmdbId()))
                .toList();
    }

    // o elenco de um filme lançado não muda; o de um anunciado pode aparecer a qualquer momento
    private static final Duration VALIDADE_ELENCO = Duration.ofDays(1);
    private static final int ELENCO_PRINCIPAL = 3;
    private final Map<Long, ElencoEmCache> cacheElenco = new ConcurrentHashMap<>();

    private record ElencoEmCache(List<Eras.Ator> elenco, Instant em) {}

    /**
     * As eras da franquia (ver Eras): o elenco principal de cada filme vem do TMDB, todos de uma
     * vez em paralelo na primeira visita e guardados. Vazio se a franquia não tem eras.
     */
    public List<Eras.Era> eras(Saga saga) {
        // no MCU e no DCU o protagonista muda de ator a cada fase: não há eras
        if (MONTADAS.containsKey(saga.colecao().getId())) return List.of();
        List<Long> ordem = new ArrayList<>(saga.tmdbIds());
        Map<Long, List<Eras.Ator>> elencos = new ConcurrentHashMap<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Long filme : ordem) executor.submit(() -> elencos.put(filme, elenco(filme)));
        }
        return Eras.dividir(ordem, elencos);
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
        CacheLimitado.guardar(cacheElenco, tmdbId, new ElencoEmCache(List.copyOf(elenco), Instant.now()));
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
     * dos filmes), e passa os filmes das coleções juntadas (e os avulsos) para a franquia principal.
     */
    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        juntarColecoes();
        montarFranquias();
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
    }

    // a franquia das juntadas fica no banco (o endereço antigo redireciona), só sem filmes
    private void juntarColecoes() {
        COLECOES_JUNTAS.forEach((principal, outras) -> {
            Optional<Franchise> destino = franchiseRepository.findFirstByTmdbCollectionId(principal);
            List<Franchise> origens = franchiseRepository.findByTmdbCollectionIdIn(outras);
            if (destino.isEmpty() || origens.isEmpty()) return;
            int movidos = movieRepository.mudarDeFranquia(origens, destino.get());
            if (movidos > 0) log.info("{} filme(s) passados para a franquia {}", movidos, destino.get().getSlug());
        });
        FILMES_JUNTOS.forEach((colecao, filmes) -> franchiseRepository.findFirstByTmdbCollectionId(colecao).ifPresent(destino -> {
            int movidos = movieRepository.colocarNaFranquia(filmes, destino);
            if (movidos > 0) log.info("{} filme(s) avulsos colocados na franquia {}", movidos, destino.getSlug());
        }));
    }

    // as franquias montadas (MCU, DCU): cria a linha com o endereço fixo, se ainda não existe, e leva
    // para ela os filmes que já estão no banco, mesmo os que ficaram na sub-coleção do TMDB
    private void montarFranquias() {
        MONTADAS.forEach((colecao, montada) -> {
            // a linha pode já existir pelo endereço/nome, de antes da franquia ser montada
            Franchise franquia = franchiseRepository.findFirstByTmdbCollectionId(colecao)
                    .or(() -> franchiseRepository.findByName(montada.nome()).filter(f -> f.getTmdbCollectionId() == null))
                    .orElseGet(() -> franchiseRepository.save(new Franchise(montada.nome())));
            if (!colecao.equals(franquia.getTmdbCollectionId())) {
                franquia.setTmdbCollectionId(colecao);
                franchiseRepository.save(franquia);
            }
            if (franquia.getSlug() == null) {
                franquia.setSlug(MovieSlugService.livre(montada.slug(), franchiseRepository::existsBySlug));
                franchiseRepository.save(franquia);
            }
            int movidos = movieRepository.colocarNaFranquiaDeVez(montada.filmes(), franquia);
            if (movidos > 0) log.info("{} filme(s) colocados na franquia {}", movidos, franquia.getSlug());
        });
    }

    /** pelo endereço; o de uma coleção juntada a outra responde com a franquia principal (e o endereço dela) */
    public Franchise porSlug(String slug) {
        return principal(franchiseRepository.findBySlug(Objects.requireNonNullElse(slug, "").trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ResourceNotFoundException("Franquia não encontrada: " + slug)));
    }

    /**
     * A saga de uma franquia, com os filmes em ordem de lançamento (os sem data no fim). Os das
     * coleções juntadas entram junto; a coleção (nome, pôster, relíquia) é a principal.
     */
    public Saga saga(Franchise franquia) {
        franquia = principal(franquia);
        Montada montada = MONTADAS.get(franquia.getTmdbCollectionId());
        if (montada != null) return sagaMontada(franquia, montada);
        TmdbCollectionDetailDTO colecao = colecao(idDaColecao(franquia));
        List<TmdbCollectionDetailDTO.Part> partes = new ArrayList<>(colecao.getParts());
        for (Long outra : COLECOES_JUNTAS.getOrDefault(colecao.getId(), List.of())) {
            try {
                partes.addAll(colecao(outra).getParts());
            } catch (Exception e) {
                // sem uma das juntadas, a saga fica com o resto
                log.warn("Falha ao buscar a coleção {} junto com a {}: {}", outra, colecao.getId(), e.getMessage());
            }
        }
        for (Long avulso : FILMES_JUNTOS.getOrDefault(colecao.getId(), List.of())) {
            try {
                partes.add(filmeAvulso(avulso));
            } catch (Exception e) {
                log.warn("Falha ao buscar o filme {} junto com a coleção {}: {}", avulso, colecao.getId(), e.getMessage());
            }
        }
        Map<Long, TmdbCollectionDetailDTO.Part> filmes = new LinkedHashMap<>();
        for (TmdbCollectionDetailDTO.Part parte : partes) {
            if (!parte.isAdult() && parte.getId() != null) filmes.putIfAbsent(parte.getId(), parte);
        }
        List<TmdbCollectionDetailDTO.Part> ordenados = new ArrayList<>(filmes.values());
        ordenados.sort(Comparator.comparing(TmdbCollectionDetailDTO.Part::getReleaseDate,
                Comparator.nullsLast(Comparator.naturalOrder())));
        return new Saga(franquia, colecao, ordenados);
    }

    // a saga de uma franquia montada: os filmes vêm da lista, a "coleção" (nome, sinopse, pôster) é
    // montada com o primeiro filme, e a ordem é a de lançamento, como nas do TMDB
    private Saga sagaMontada(Franchise franquia, Montada montada) {
        // as consultas correm em paralelo (o MCU tem quarenta filmes) e ficam no cache como os avulsos
        Map<Long, TmdbCollectionDetailDTO.Part> achados = new ConcurrentHashMap<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Long tmdbId : montada.filmes()) executor.submit(() -> {
                try {
                    achados.put(tmdbId, filmeAvulso(tmdbId));
                } catch (Exception e) {
                    // sem um dos filmes, a saga fica com o resto
                    log.warn("Falha ao buscar o filme {} da franquia {}: {}", tmdbId, montada.slug(), e.getMessage());
                }
            });
        }
        List<TmdbCollectionDetailDTO.Part> partes = new ArrayList<>(achados.values());
        partes.sort(Comparator.comparing(TmdbCollectionDetailDTO.Part::getReleaseDate,
                Comparator.nullsLast(Comparator.naturalOrder())));
        TmdbCollectionDetailDTO colecao = new TmdbCollectionDetailDTO();
        colecao.setId(franquia.getTmdbCollectionId());
        colecao.setName(montada.nome());
        colecao.setOverview(montada.sinopse());
        if (!partes.isEmpty()) {
            colecao.setPosterPath(partes.getFirst().getPosterPath());
            colecao.setBackdropPath(partes.getFirst().getBackdropPath());
        }
        colecao.setParts(partes);
        return new Saga(franquia, colecao, partes);
    }

    /** a franquia de um filme do banco, se ele tiver uma (para conferir a conquista depois de um registro) */
    public Optional<Franchise> doFilme(Long movieId) {
        return movieRepository.findById(movieId).map(Movie::getFranchise).map(this::principal);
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
        CacheLimitado.guardar(cacheColecao, id, new ColecaoEmCache(colecao, Instant.now()));
        return colecao;
    }

    /**
     * Séries da franquia. As coleções do TMDB só têm filmes, então elas vêm da busca de séries pelo
     * nome da franquia: entram as que se chamam "Franquia: ..." ("Duna: A Profecia", "Alien: Earth"),
     * fora reality, talk show, jornal e documentário. As que não levam o nome
     * (Andor, The Mandalorian) estão em SERIES_DA_FRANQUIA. Não contam no progresso nem na conquista.
     */
    public List<SerieDaFranquia> series(Franchise franquia) {
        franquia = principal(franquia);
        SeriesEmCache emCache = cacheSeries.get(franquia.getId());
        if (emCache != null && emCache.em().plus(VALIDADE_COLECAO).isAfter(Instant.now())) return emCache.series();

        Montada montada = MONTADAS.get(franquia.getTmdbCollectionId());
        if (montada != null) {
            List<SerieDaFranquia> daLista = seriesMontada(montada);
            CacheLimitado.guardar(cacheSeries, franquia.getId(), new SeriesEmCache(daLista, Instant.now()));
            return daLista;
        }

        String nome = nomeDeExibicao(franquia.getName());
        Map<Long, SerieDaFranquia> series = new LinkedHashMap<>();
        for (TmdbTvSummaryDTO serie : tmdbClient.pesquisarSeries(nome).getResults()) {
            if (serie.getId() == null || serie.getPosterPath() == null || !pertenceAFranquia(serie.getName(), nome)) continue;
            if (serie.getGenreIds().stream().anyMatch(GENEROS_FORA_DAS_SERIES::contains)) continue;
            series.put(serie.getId(), new SerieDaFranquia(serie.getId(), serie.getName(), serie.getFirstAirDate(), serie.getPosterPath()));
        }
        for (Long tmdbId : SERIES_DA_FRANQUIA.getOrDefault(franquia.getSlug(), List.of())) {
            if (series.containsKey(tmdbId)) continue;
            try {
                TmdbTvDetailDTO serie = tmdbClient.buscarSerieSemElenco(tmdbId);
                if (serie != null) series.put(tmdbId, new SerieDaFranquia(tmdbId, serie.getName(), serie.getFirstAirDate(), serie.getPosterPath()));
            } catch (Exception e) {
                log.warn("Falha ao buscar a série {} da franquia {}: {}", tmdbId, franquia.getSlug(), e.getMessage());
            }
        }
        List<SerieDaFranquia> ordenadas = new ArrayList<>(series.values());
        ordenadas.sort(Comparator.comparing(SerieDaFranquia::estreia, Comparator.nullsLast(Comparator.naturalOrder())));
        CacheLimitado.guardar(cacheSeries, franquia.getId(), new SeriesEmCache(List.copyOf(ordenadas), Instant.now()));
        return ordenadas;
    }

    // as séries de uma franquia montada, na ordem de estreia
    private List<SerieDaFranquia> seriesMontada(Montada montada) {
        Map<Long, SerieDaFranquia> achadas = new ConcurrentHashMap<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Long tmdbId : montada.series()) executor.submit(() -> {
                try {
                    TmdbTvDetailDTO serie = tmdbClient.buscarSerieSemElenco(tmdbId);
                    if (serie != null) achadas.put(tmdbId, new SerieDaFranquia(tmdbId, serie.getName(), serie.getFirstAirDate(), serie.getPosterPath()));
                } catch (Exception e) {
                    log.warn("Falha ao buscar a série {} da franquia {}: {}", tmdbId, montada.slug(), e.getMessage());
                }
            });
        }
        List<SerieDaFranquia> series = new ArrayList<>(achadas.values());
        series.sort(Comparator.comparing(SerieDaFranquia::estreia, Comparator.nullsLast(Comparator.naturalOrder())));
        return List.copyOf(series);
    }

    public record SerieDaFranquia(Long tmdbId, String nome, String estreia, String posterPath) {
        public SerieDaFranquia {
            if (estreia != null && estreia.isEmpty()) estreia = null;
        }
    }

    private record SeriesEmCache(List<SerieDaFranquia> series, Instant em) {}
    private final Map<Long, SeriesEmCache> cacheSeries = new ConcurrentHashMap<>();

    // gêneros de TV do TMDB que são programas, e não séries: Talk, News, Reality e Documentary
    private static final Set<Integer> GENEROS_FORA_DAS_SERIES = Set.of(10767, 10763, 10764, 99);

    // séries que não levam o nome da franquia, pelo endereço dela (ids de série do TMDB)
    private static final Map<String, List<Long>> SERIES_DA_FRANQUIA = Map.of(
            // Andor, The Mandalorian, Obi-Wan Kenobi, O Livro de Boba Fett, Ahsoka, The Acolyte, Skeleton Crew
            "star-wars", List.of(83867L, 82856L, 92830L, 115036L, 114461L, 114479L, 202879L),
            // Jurassic World: Acampamento Jurássico e Teoria do Caos
            "jurassic-park", List.of(93741L, 237512L));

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
    private static final int TERMO_MIN = 2;
    // candidatas que o banco devolve para a nota final escolher as melhores
    private static final int CANDIDATAS = 10;
    /**
     * Franquias pelo nome, sem acento nem caixa e tolerando erro de digitação (V7): primeiro a de nome
     * igual ("james bond"), depois as que começam com o termo, depois as que o têm como palavras inteiras
     * (ver Relevancia). A busca global usa as candidatas e a nota direto.
     */
    public List<FranchiseSummaryDTO> pesquisar(String termo) {
        record Achada(Franchise franquia, double nota) {}
        List<Achada> achadas = new ArrayList<>();
        for (Franchise franquia : candidatas(termo)) {
            double nota = relevancia(termo, franquia);
            if (nota >= Relevancia.MINIMA) achadas.add(new Achada(franquia, nota));
        }
        achadas.sort(Comparator.comparingDouble(Achada::nota).reversed());
        return achadas.stream().limit(MAX_RESULTADOS).map(a -> resumo(a.franquia())).toList();
    }

    /**
     * As franquias cujo nome contém o termo ou se parece com ele, sem nota (ver Relevancia). As das
     * coleções juntadas a outra ficam de fora: os filmes delas trazem a principal.
     */
    public List<Franchise> candidatas(String termo) {
        if (paraComparar(termo).length() < TERMO_MIN) return List.of();
        return franchiseRepository.buscarPorNome(termo.trim(), CANDIDATAS).stream()
                .filter(f -> colecaoPrincipal(f.getTmdbCollectionId()) == null)
                .filter(f -> montadaDaColecao(f.getTmdbCollectionId()) == null)
                .toList();
    }

    /** a nota pelo nome que a página mostra ("Toy Story"), sem o "Coleção" do TMDB */
    public static double relevancia(String termo, Franchise franquia) {
        return Relevancia.pontuar(termo, nomeDeExibicao(franquia.getName()));
    }

    /** a franquia como aparece nos resultados: pôster da coleção, quantos filmes e de quando a quando */
    public FranchiseSummaryDTO resumo(Franchise franquia) {
        String nome = nomeDeExibicao(franquia.getName());
        try {
            Saga saga = saga(franquia);
            List<Integer> anos = saga.filmes().stream().map(TmdbCollectionDetailDTO.Part::getReleaseDate)
                    .filter(Objects::nonNull).map(d -> Integer.valueOf(d.substring(0, 4))).toList();
            return new FranchiseSummaryDTO(saga.franquia().getSlug(), saga.nome(), saga.colecao().getPosterPath(),
                    saga.colecao().getBackdropPath(), saga.filmes().size(),
                    anos.isEmpty() ? null : anos.getFirst(), anos.isEmpty() ? null : anos.getLast());
        } catch (Exception e) {
            // sem a coleção, a franquia aparece só com o nome
            return new FranchiseSummaryDTO(franquia.getSlug(), nome, null, null, null, null, null);
        }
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
                    foraDaSerie(parte.getId())));
        }
        TmdbCollectionDetailDTO colecao = saga.colecao();
        List<FranchiseDTO.Show> series = seriesDaPagina(saga.franquia());
        Set<Long> seriesIds = new HashSet<>();
        series.forEach(s -> seriesIds.add(s.tmdbId()));
        List<FranchiseDTO.Chronology> cronologia = cronologia(colecao.getId(), tmdbIds, seriesIds).stream()
                .map(t -> new FranchiseDTO.Chronology(t.serie() ? "SERIES" : "MOVIE", t.tmdbId()))
                .toList();
        return new FranchiseDTO(saga.franquia().getSlug(), saga.nome(), colecao.getId(), colecao.getOverview(),
                colecao.getPosterPath(), colecao.getBackdropPath(), filmes, series, erasDaPagina(saga), cronologia);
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

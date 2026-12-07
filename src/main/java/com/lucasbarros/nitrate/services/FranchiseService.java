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

    /** preenche o endereço das franquias que ainda não têm, tudo de uma vez (como os slugs dos filmes) */
    @Override
    @Transactional
    public void run(ApplicationArguments args) {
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

    public Franchise porSlug(String slug) {
        return franchiseRepository.findBySlug(Objects.requireNonNullElse(slug, "").trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ResourceNotFoundException("Franquia não encontrada: " + slug));
    }

    /** a saga de uma franquia, com os filmes em ordem de lançamento (os sem data no fim) */
    public Saga saga(Franchise franquia) {
        TmdbCollectionDetailDTO colecao = colecao(idDaColecao(franquia));
        List<TmdbCollectionDetailDTO.Part> filmes = new ArrayList<>();
        for (TmdbCollectionDetailDTO.Part parte : colecao.getParts()) {
            if (!parte.isAdult() && parte.getId() != null) filmes.add(parte);
        }
        filmes.sort(Comparator.comparing(TmdbCollectionDetailDTO.Part::getReleaseDate,
                Comparator.nullsLast(Comparator.naturalOrder())));
        return new Saga(franquia, colecao, filmes);
    }

    /** a franquia de um filme do banco, se ele tiver uma (para conferir a conquista depois de um registro) */
    public Optional<Franchise> doFilme(Long movieId) {
        return movieRepository.findById(movieId).map(Movie::getFranchise);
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
        SeriesEmCache emCache = cacheSeries.get(franquia.getId());
        if (emCache != null && emCache.em().plus(VALIDADE_COLECAO).isAfter(Instant.now())) return emCache.series();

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

    /** as franquias cujo nome contém o termo ou se parece com ele, sem nota (ver Relevancia) */
    public List<Franchise> candidatas(String termo) {
        if (paraComparar(termo).length() < TERMO_MIN) return List.of();
        return franchiseRepository.buscarPorNome(termo.trim(), CANDIDATAS);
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
            return new FranchiseSummaryDTO(franquia.getSlug(), nome, saga.colecao().getPosterPath(),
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
        return new FranchiseDTO(saga.franquia().getSlug(), saga.nome(), colecao.getId(), colecao.getOverview(),
                colecao.getPosterPath(), colecao.getBackdropPath(), filmes, seriesDaPagina(saga.franquia()),
                erasDaPagina(saga));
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

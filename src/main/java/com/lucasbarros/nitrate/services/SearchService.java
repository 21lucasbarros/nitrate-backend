package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.FranchiseSummaryDTO;
import com.lucasbarros.nitrate.dto.GenreSearchResultDTO;
import com.lucasbarros.nitrate.dto.GlobalSearchDTO;
import com.lucasbarros.nitrate.dto.GlobalSearchDTO.Group;
import com.lucasbarros.nitrate.dto.GlobalSearchDTO.Hit;
import com.lucasbarros.nitrate.dto.GlobalSearchDTO.Related;
import com.lucasbarros.nitrate.dto.GlobalSearchDTO.Type;
import com.lucasbarros.nitrate.dto.MovieSearchResultDTO;
import com.lucasbarros.nitrate.dto.PersonSummaryDTO;
import com.lucasbarros.nitrate.dto.SeriesSearchResultDTO;
import com.lucasbarros.nitrate.entities.Franchise;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.Series;
import com.lucasbarros.nitrate.repositories.GenreRepository;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.SeriesRepository;
import com.lucasbarros.nitrate.services.exceptions.ServicoIndisponivelException;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCollectionDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieSummaryDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonCreditDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbTvSummaryDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;

/**
 * A busca global: franquias, filmes, séries, pessoas e gêneros num pedido só, agrupados por tipo e
 * ordenados pelo que a pessoa provavelmente procurou.
 *
 * <ol>
 *   <li>Candidatos: filmes, séries e pessoas do TMDB (o catálogo inteiro, com a BuscaTolerante) em
 *   paralelo; franquias, gêneros e os títulos já no Nitrate no banco, sem acento e por trigramas (V7).</li>
 *   <li>Nota de cada um pelo nome (Relevancia): título traduzido, original e em outras línguas
 *   (TitulosAlternativos), nome e sobrenome da pessoa, nome e apelidos da franquia, gênero. Na
 *   ordenação, a qualidade textual é combinada com o destaque estrutural já disponível (votos no
 *   TMDB, popularidade/obras da pessoa, catálogo de franquias e volume de títulos do gênero), para
 *   desempatar homônimos sem deixar correspondências parciais superarem exatas.</li>
 *   <li>Relações do catálogo: a pessoa ou a franquia que está entre os principais resultados traz os
 *   filmes dela (e as séries, na franquia); um filme que bateu bem traz a franquia dele. O que vem
 *   por relação vale uma fração da nota de quem trouxe, então nunca passa à frente dele.</li>
 *   <li>Grupos: cada tipo com os melhores até o limite, e os grupos pela nota do melhor de cada um.</li>
 * </ol>
 *
 * Só dados do catálogo: nada de conta, registro ou lista de ninguém.
 */
@Service
public class SearchService {

    private static final Logger log = LoggerFactory.getLogger(SearchService.class);

    static final int TERMO_MIN = 2;
    static final int LIMITE_PADRAO = 6;
    static final int LIMITE_MAX = 20;
    // cada franquia mostrada pede a coleção ao TMDB (com cache); mais de três gêneros é ruído
    static final int FRANQUIAS_MAX = 3;
    static final int GENEROS_MAX = 3;
    // candidatos de cada tabela do banco
    private static final int CANDIDATOS_LOCAIS = 10;

    // o TMDB achou o título por um nome que não conhecemos (só pedimos os outros nomes dos primeiros): vale o mínimo
    static final double PISO_TMDB = Relevancia.MINIMA;
    // o que vem por relação vale esta fração da nota de quem o trouxe
    static final double RELACIONADO = 0.7;
    // só traz os filmes de uma pessoa ou franquia que é um dos resultados principais
    static final double EXPANSAO_MINIMA = 0.5;
    static final double EXPANSAO_FOLGA = 0.1;
    // a franquia de um filme só entra se o filme bateu com o termo pelas palavras do título
    static final double FRANQUIA_DO_FILME_MINIMA = Relevancia.PALAVRAS;
    // dentro de uma relação, a ordem de quem a trouxe (a filmografia como a página da pessoa, a saga em ordem de lançamento)
    private static final double DEGRAU_RELACIONADO = 0.0001;

    // peso do destaque (votos no TMDB, popularidade da pessoa, catálogo de franquias/gêneros) sobre a nota textual:
    // desempata homônimos ("Scarface" filme vs pessoa) e evita que títulos parciais ou obscuros superem resultados notórios
    static final double PESO_DESTAQUE = 0.16;

    // desempate quando a pontuação final (relevância textual + destaque) empata: o que reúne títulos
    // (franquia, gênero) vem antes do título solto, e filmes/séries antes de pessoas em empates puros
    private static final List<Type> PRIORIDADE = List.of(Type.FRANCHISE, Type.GENRE, Type.MOVIE, Type.SERIES, Type.PERSON);

    // o resultado não depende de quem busca: o mesmo termo, por alguns minutos, não volta ao TMDB
    private static final Duration VALIDADE = Duration.ofMinutes(10);
    private SearchCache searchCache = new InMemorySearchCache();

    @Autowired(required = false)
    void setSearchCache(SearchCache searchCache) {
        if (searchCache != null) this.searchCache = searchCache;
    }

    @Autowired private MovieService movieService;
    @Autowired private SeriesService seriesService;
    @Autowired private PersonService personService;
    @Autowired private FranchiseService franchiseService;
    @Autowired private MovieRepository movieRepository;
    @Autowired private SeriesRepository seriesRepository;
    @Autowired private GenreRepository genreRepository;
    @Autowired private TitulosAlternativos titulosAlternativos;

    /** um filme ou uma série antes de saber se já está no banco */
    record Titulo(Long tmdbId, String nome, Integer ano, String posterPath, String overview, Double nota) {}

    /** um resultado em montagem: `nota` é a relevância textual (0..1); `pontuacao` combina texto e destaque para ordenar */
    private record Achado(Type tipo, Object chave, Object fonte, double nota, double pontuacao, Related via) {}

    private record GrupoRanqueado(Group grupo, double pontuacao) {}

    /** o que uma busca juntou, sem repetir: o mesmo resultado por dois caminhos fica com a maior pontuação */
    private static final class Achados {
        private final Map<String, Achado> porChave = new LinkedHashMap<>();

        void adicionar(Type tipo, Object chave, Object fonte, double nota, double pontuacao, Related via) {
            Achado novo = new Achado(tipo, chave, fonte, nota, pontuacao, via);
            // a fonte que chegou primeiro fica (a busca do TMDB traz a sinopse; a filmografia, não)
            porChave.merge(tipo + ":" + chave, novo,
                    (antigo, n) -> n.pontuacao() > antigo.pontuacao()
                            ? new Achado(tipo, chave, antigo.fonte(), n.nota(), n.pontuacao(), n.via())
                            : antigo);
        }

        /** do tipo, que valem aparecer, da maior para a menor pontuação (o empate mantém a ordem de chegada) */
        List<Achado> doTipo(Type tipo) {
            return porChave.values().stream()
                    .filter(a -> a.tipo() == tipo && (a.via() != null || a.nota() >= Relevancia.MINIMA))
                    .sorted(Comparator.comparingDouble(Achado::pontuacao).reversed())
                    .toList();
        }

        Achado melhor(Type tipo) {
            List<Achado> doTipo = doTipo(tipo);
            return doTipo.isEmpty() ? null : doTipo.getFirst();
        }

        double melhorPontuacao() {
            return porChave.values().stream().mapToDouble(Achado::pontuacao).max().orElse(0);
        }
    }

    /** as fontes que falharam nesta busca: com alguma, o resultado não vai para o cache */
    private static final class Falhas {
        private final Set<String> fontes = ConcurrentHashMap.newKeySet();
    }

    public GlobalSearchDTO pesquisar(String termo, Integer limite) {
        String busca = termo == null ? "" : termo.trim();
        String normalizado = BuscaTolerante.normalizar(busca);
        if (normalizado.length() < TERMO_MIN) return new GlobalSearchDTO(busca, List.of());
        int porGrupo = limite == null ? LIMITE_PADRAO : Math.clamp(limite, 1, LIMITE_MAX);

        String chave = normalizado + "|" + porGrupo;
        Optional<List<Group>> emCache = buscarNoCache(chave);
        if (emCache.isPresent()) {
            return new GlobalSearchDTO(busca, emCache.get());
        }

        Falhas falhas = new Falhas();
        List<Group> grupos = buscar(busca, porGrupo, falhas);
        // sem o TMDB e sem nada no banco, "nada encontrado" seria mentira
        if (grupos.isEmpty() && falhas.fontes.containsAll(List.of("filmes", "séries", "pessoas"))) {
            throw new ServicoIndisponivelException("A busca está indisponível agora. Tente de novo em instantes.");
        }
        if (falhas.fontes.isEmpty()) guardarNoCache(chave, grupos);
        return new GlobalSearchDTO(busca, grupos);
    }

    // fail-open: se um cache compartilhado futuro (ex.: Redis) ficar fora do ar, a busca segue sem falhar
    private Optional<List<Group>> buscarNoCache(String chave) {
        try {
            return searchCache.buscar(chave);
        } catch (Exception e) {
            log.warn("Falha ao ler cache da busca: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private void guardarNoCache(String chave, List<Group> grupos) {
        try {
            searchCache.guardar(chave, grupos, VALIDADE);
        } catch (Exception e) {
            log.warn("Falha ao gravar cache da busca: {}", e.getMessage());
        }
    }

    private List<Group> buscar(String busca, int porGrupo, Falhas falhas) {
        Achados achados = new Achados();
        Map<Long, Movie> filmesNoBanco = new HashMap<>();
        Map<Long, Series> seriesNoBanco = new HashMap<>();
        // todos os nomes conhecidos de cada título, para dizer por qual deles a busca o achou
        Map<Long, List<String>> nomesDosFilmes = new HashMap<>();
        Map<Long, List<String>> nomesDasSeries = new HashMap<>();
        // votos do TMDB por título, preservados quando o mesmo item também vem do catálogo local
        Map<Long, Integer> votosDosFilmes = new HashMap<>();
        Map<Long, Integer> votosDasSeries = new HashMap<>();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<List<TmdbMovieSummaryDTO>> filmesTmdb = executor.submit(() -> movieService.pesquisarNoTmdb(busca));
            Future<List<TmdbTvSummaryDTO>> seriesTmdb = executor.submit(() -> seriesService.pesquisarNoTmdb(busca));
            Future<List<PersonSummaryDTO>> pessoas = executor.submit(() -> personService.pesquisar(busca));

            // o banco na thread da requisição, uma consulta de cada vez: são rápidas (índices do V7) e
            // assim uma busca não ocupa várias conexões do pool
            List<Franchise> franquias = seguro(falhas, "franquias", () -> franchiseService.candidatas(busca));
            List<Object[]> generos = seguro(falhas, "gêneros", () -> genreRepository.buscarPorNome(busca, CANDIDATOS_LOCAIS));
            List<Movie> filmesLocais = seguro(falhas, "filmes do catálogo", () -> movieRepository.buscarPorTitulo(busca, CANDIDATOS_LOCAIS));
            List<Series> seriesLocais = seguro(falhas, "séries do catálogo", () -> seriesRepository.buscarPorNome(busca, CANDIDATOS_LOCAIS));

            for (Franchise franquia : franquias) {
                double nota = FranchiseService.relevancia(busca, franquia);
                achados.adicionar(Type.FRANCHISE, franquia.getId(), franquia, nota,
                        pontuar(nota, destaqueFranquia(franquia)), null);
            }
            for (Object[] linha : generos) {
                GenreSearchResultDTO genero = new GenreSearchResultDTO((String) linha[0],
                        ((Number) linha[1]).longValue(), ((Number) linha[2]).longValue());
                double nota = Relevancia.pontuar(busca, genero.name());
                achados.adicionar(Type.GENRE, genero.name(), genero, nota,
                        pontuar(nota, destaqueGenero(genero)), null);
            }

            for (TmdbMovieSummaryDTO filme : esperar(falhas, "filmes", filmesTmdb)) {
                if (filme.getId() == null) continue;
                nomes(nomesDosFilmes, filme.getId(), filme.titulos());
                votosDosFilmes.put(filme.getId(), filme.getVoteCount());
                double nota = Math.max(PISO_TMDB, Relevancia.pontuar(busca, filme.titulos()));
                achados.adicionar(Type.MOVIE, filme.getId(), new Titulo(filme.getId(), filme.getTitle(),
                        MovieSearchResultDTO.ano(filme.getReleaseDate()), filme.getPosterPath(), filme.getOverview(),
                        filme.getVoteAverage()), nota, pontuar(nota, destaqueFilme(filme.getVoteCount())), null);
            }
            // os do catálogo podem ter batido por um nome em outra língua (a consulta procura neles também)
            Map<Long, List<String>> outrosDosFilmes = titulosAlternativos.conhecidos(TitulosAlternativos.Tipo.FILME,
                    filmesLocais.stream().map(Movie::getTmdbId).toList());
            for (Movie filme : filmesLocais) {
                filmesNoBanco.put(filme.getTmdbId(), filme);
                List<String> nomes = nomes(nomesDosFilmes, filme.getTmdbId(), comOutros(filme.getTitle(), outrosDosFilmes.get(filme.getTmdbId())));
                double nota = Relevancia.pontuar(busca, nomes);
                int votos = votosDosFilmes.getOrDefault(filme.getTmdbId(), 0);
                achados.adicionar(Type.MOVIE, filme.getTmdbId(), titulo(filme), nota,
                        pontuar(nota, destaqueFilme(votos)), null);
            }

            for (TmdbTvSummaryDTO serie : esperar(falhas, "séries", seriesTmdb)) {
                if (serie.getId() == null) continue;
                nomes(nomesDasSeries, serie.getId(), serie.titulos());
                votosDasSeries.put(serie.getId(), serie.getVoteCount());
                double nota = Math.max(PISO_TMDB, Relevancia.pontuar(busca, serie.titulos()));
                String sinopse = serie.getOverview() == null || serie.getOverview().isBlank() ? null : serie.getOverview();
                achados.adicionar(Type.SERIES, serie.getId(), new Titulo(serie.getId(), serie.getName(),
                        SeriesSearchResultDTO.ano(serie.getFirstAirDate()), serie.getPosterPath(), sinopse,
                        serie.getVoteAverage()), nota, pontuar(nota, destaqueSerie(serie.getVoteCount())), null);
            }
            Map<Long, List<String>> outrosDasSeries = titulosAlternativos.conhecidos(TitulosAlternativos.Tipo.SERIE,
                    seriesLocais.stream().map(Series::getTmdbId).toList());
            for (Series serie : seriesLocais) {
                seriesNoBanco.put(serie.getTmdbId(), serie);
                List<String> nomes = nomes(nomesDasSeries, serie.getTmdbId(), comOutros(serie.getName(), outrosDasSeries.get(serie.getTmdbId())));
                double nota = Relevancia.pontuar(busca, nomes);
                int votos = votosDasSeries.getOrDefault(serie.getTmdbId(), 0);
                achados.adicionar(Type.SERIES, serie.getTmdbId(), titulo(serie), nota,
                        pontuar(nota, destaqueSerie(votos)), null);
            }

            // pessoas não têm título original: sem piso, quem só lembra o nome de longe fica de fora
            for (PersonSummaryDTO pessoa : esperar(falhas, "pessoas", pessoas)) {
                double nota = Relevancia.pontuarPessoa(busca, pessoa.getName());
                achados.adicionar(Type.PERSON, pessoa.getTmdbId(), pessoa, nota,
                        pontuar(nota, destaquePessoa(pessoa)), null);
            }
        }

        relacionar(achados, porGrupo, falhas);

        // os ids locais só dos que vão aparecer, numa consulta por tipo
        List<Achado> filmes = limitar(achados.doTipo(Type.MOVIE), porGrupo);
        List<Achado> series = limitar(achados.doTipo(Type.SERIES), porGrupo);
        completarDoBanco(filmes, filmesNoBanco, ids -> movieRepository.findByTmdbIdIn(ids), Movie::getTmdbId, falhas);
        completarDoBanco(series, seriesNoBanco, ids -> seriesRepository.findByTmdbIdIn(ids), Series::getTmdbId, falhas);

        franquiasDosFilmes(achados, filmes, filmesNoBanco);
        List<Achado> franquias = limitar(achados.doTipo(Type.FRANCHISE), Math.min(porGrupo, FRANQUIAS_MAX));
        Map<Long, FranchiseSummaryDTO> resumos = resumos(franquias);

        List<GrupoRanqueado> grupos = new ArrayList<>();
        adicionarGrupo(grupos, Type.FRANCHISE, franquias, a -> resumos.get(((Franchise) a.fonte()).getId()));
        adicionarGrupo(grupos, Type.MOVIE, filmes, a -> filme((Titulo) a.fonte(), filmesNoBanco.get((Long) a.chave()),
                outroNome(busca, a, nomesDosFilmes)));
        adicionarGrupo(grupos, Type.SERIES, series, a -> serie((Titulo) a.fonte(), seriesNoBanco.get((Long) a.chave()),
                outroNome(busca, a, nomesDasSeries)));
        adicionarGrupo(grupos, Type.PERSON, limitar(achados.doTipo(Type.PERSON), porGrupo), Achado::fonte);
        adicionarGrupo(grupos, Type.GENRE, limitar(achados.doTipo(Type.GENRE), Math.min(porGrupo, GENEROS_MAX)), Achado::fonte);
        grupos.sort(Comparator.comparingLong((GrupoRanqueado g) -> -Math.round(g.pontuacao() * 1000))
                .thenComparingInt(g -> PRIORIDADE.indexOf(g.grupo().type())));
        return grupos.stream().map(GrupoRanqueado::grupo).toList();
    }

    /**
     * A pessoa ou a franquia que é um dos resultados principais traz os filmes dela (a franquia também
     * as séries). As duas consultas ao TMDB têm cache e correm em paralelo.
     */
    private void relacionar(Achados achados, int porGrupo, Falhas falhas) {
        double topo = achados.melhorPontuacao();
        Achado pessoa = principal(achados.melhor(Type.PERSON), topo);
        Achado franquia = principal(achados.melhor(Type.FRANCHISE), topo);
        if (pessoa == null && franquia == null) return;

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<PersonService.Filmografia> filmografia = pessoa == null ? null
                    : executor.submit(() -> personService.filmografia(((PersonSummaryDTO) pessoa.fonte()).getTmdbId()));
            Future<FranchiseService.Saga> saga = franquia == null ? null
                    : executor.submit(() -> franchiseService.saga((Franchise) franquia.fonte()));
            Future<List<FranchiseService.SerieDaFranquia>> seriesDaFranquia = franquia == null ? null
                    : executor.submit(() -> franchiseService.series((Franchise) franquia.fonte()));

            if (filmografia != null) {
                PersonService.Filmografia f = esperarUm(falhas, "filmografia", filmografia);
                if (f != null) filmesDaPessoa(achados, pessoa, f, porGrupo);
            }
            if (saga != null) {
                FranchiseService.Saga s = esperarUm(falhas, "saga", saga);
                if (s != null) filmesDaFranquia(achados, franquia, s.filmes(), porGrupo);
                List<FranchiseService.SerieDaFranquia> doTmdb = esperarUm(falhas, "séries da franquia", seriesDaFranquia);
                if (doTmdb != null) seriesDaFranquia(achados, franquia, doTmdb, porGrupo);
            }
        }
    }

    /** só expande quem bateu com o termo e está perto do melhor resultado */
    private static Achado principal(Achado achado, double topoPontuacao) {
        if (achado == null || achado.via() != null) return null;
        return achado.nota() >= EXPANSAO_MINIMA && achado.pontuacao() >= topoPontuacao - EXPANSAO_FOLGA ? achado : null;
    }

    private static double relacionado(double notaDeQuemTrouxe, int posicao) {
        return notaDeQuemTrouxe * RELACIONADO - posicao * DEGRAU_RELACIONADO;
    }

    /** combina a nota textual (0..1) com o destaque normalizado (0..1): destaque escala com a qualidade textual */
    static double pontuar(double nota, double destaque) {
        if (nota <= 0) return 0;
        return nota * (1.0 + PESO_DESTAQUE * Math.clamp(destaque, 0.0, 1.0));
    }

    static double destaqueFilme(int voteCount) {
        if (voteCount <= 0) return 0;
        return Math.min(1.0, Math.log10(1.0 + voteCount / 50.0) / 2.48);
    }

    static double destaqueSerie(int voteCount) {
        if (voteCount <= 0) return 0;
        return Math.min(1.0, Math.log10(1.0 + voteCount / 40.0) / 2.40);
    }

    static double destaquePessoa(PersonSummaryDTO pessoa) {
        if (pessoa == null) return 0;
        double popNorm = Math.min(1.0, Math.log10(1.0 + Math.max(0.0, pessoa.getPopularity())) / 1.7);
        double obras = Math.min(3, pessoa.getKnownFor() == null ? 0 : pessoa.getKnownFor().size()) / 3.0;
        double foto = pessoa.getProfilePath() != null && !pessoa.getProfilePath().isBlank() ? 1.0 : 0.0;
        return 0.75 * popNorm + 0.20 * obras + 0.05 * foto;
    }

    static double destaqueFranquia(Franchise franquia) {
        return FranchiseService.tipoNoCatalogo(franquia) == CatalogoDeFranquias.Tipo.SAGA ? 0.90 : 1.0;
    }

    static double destaqueGenero(GenreSearchResultDTO genero) {
        long total = Math.max(0, genero.movies() + genero.series());
        return total == 0 ? 0.0 : Math.min(1.0, Math.log10(1.0 + total) / 2.5);
    }

    /** o que dirigiu e onde atuou, na ordem da página da pessoa: quem dirige, os dirigidos primeiro */
    private static void filmesDaPessoa(Achados achados, Achado achado, PersonService.Filmografia filmografia, int limite) {
        PersonSummaryDTO pessoa = (PersonSummaryDTO) achado.fonte();
        boolean dirigeAntes = "Directing".equals(pessoa.getDepartment())
                || (!"Acting".equals(pessoa.getDepartment()) && !filmografia.dirigidos().isEmpty());
        Map<String, List<TmdbPersonCreditDTO>> listas = new LinkedHashMap<>();
        if (dirigeAntes) listas.put("DIRECTOR", filmografia.dirigidos());
        listas.put("ACTOR", filmografia.atuados());
        if (!dirigeAntes) listas.put("DIRECTOR", filmografia.dirigidos());

        Set<Long> vistos = new LinkedHashSet<>();
        for (Map.Entry<String, List<TmdbPersonCreditDTO>> lista : listas.entrySet()) {
            for (TmdbPersonCreditDTO credito : lista.getValue()) {
                if (vistos.size() >= limite) return;
                if (credito.getId() == null || !vistos.add(credito.getId())) continue;
                double notaRel = relacionado(achado.nota(), vistos.size());
                achados.adicionar(Type.MOVIE, credito.getId(), new Titulo(credito.getId(), credito.getTitle(),
                                MovieSearchResultDTO.ano(credito.getReleaseDate()), credito.getPosterPath(), null,
                                credito.getVoteAverage()),
                        notaRel, notaRel, new Related(lista.getKey(), pessoa.getName()));
            }
        }
    }

    private static void filmesDaFranquia(Achados achados, Achado achado, List<TmdbCollectionDetailDTO.Part> filmes, int limite) {
        String nome = FranchiseService.nomeDeExibicao(((Franchise) achado.fonte()).getName());
        int posicao = 0;
        for (TmdbCollectionDetailDTO.Part filme : filmes) {
            if (posicao >= limite) return;
            double notaRel = relacionado(achado.nota(), posicao++);
            achados.adicionar(Type.MOVIE, filme.getId(), new Titulo(filme.getId(), filme.getTitle(),
                            MovieSearchResultDTO.ano(filme.getReleaseDate()), filme.getPosterPath(), null, filme.getVoteAverage()),
                    notaRel, notaRel, new Related("FRANCHISE", nome));
        }
    }

    private static void seriesDaFranquia(Achados achados, Achado achado, List<FranchiseService.SerieDaFranquia> series, int limite) {
        String nome = FranchiseService.nomeDeExibicao(((Franchise) achado.fonte()).getName());
        int posicao = 0;
        for (FranchiseService.SerieDaFranquia serie : series) {
            if (posicao >= limite) return;
            double notaRel = relacionado(achado.nota(), posicao++);
            achados.adicionar(Type.SERIES, serie.tmdbId(), new Titulo(serie.tmdbId(), serie.nome(),
                            SeriesSearchResultDTO.ano(serie.estreia()), serie.posterPath(), null, null),
                    notaRel, notaRel, new Related("FRANCHISE", nome));
        }
    }

    /**
     * O filme que bateu pelo título traz a franquia dele, se ela é do catálogo (só os que já estão no
     * banco sabem a franquia)
     */
    private void franquiasDosFilmes(Achados achados, List<Achado> filmes, Map<Long, Movie> noBanco) {
        for (Achado filme : filmes) {
            if (filme.via() != null || filme.nota() < FRANQUIA_DO_FILME_MINIMA) continue;
            Movie local = noBanco.get((Long) filme.chave());
            Franchise franquia = local == null ? null : local.getFranchise();
            if (franquia == null || franquia.getSlug() == null || !franchiseService.catalogada(franquia)) continue;
            double notaRel = filme.nota() * RELACIONADO;
            achados.adicionar(Type.FRANCHISE, franquia.getId(), franquia, notaRel, notaRel,
                    new Related("MOVIE", local.getTitle()));
        }
    }

    /** o pôster e os anos de cada franquia vêm da coleção do TMDB (com cache), em paralelo */
    private Map<Long, FranchiseSummaryDTO> resumos(List<Achado> franquias) {
        Map<Long, FranchiseSummaryDTO> resumos = new ConcurrentHashMap<>();
        if (franquias.isEmpty()) return resumos;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Achado achado : franquias) {
                Franchise franquia = (Franchise) achado.fonte();
                // o resumo não falha: sem a coleção, fica só o nome
                executor.submit(() -> resumos.put(franquia.getId(), franchiseService.resumo(franquia)));
            }
        }
        return resumos;
    }

    private <T> void completarDoBanco(List<Achado> achados, Map<Long, T> noBanco,
                                      Function<Set<Long>, List<T>> buscar,
                                      Function<T, Long> tmdbId, Falhas falhas) {
        Set<Long> faltam = new LinkedHashSet<>();
        for (Achado achado : achados) {
            Long id = (Long) achado.chave();
            if (!noBanco.containsKey(id)) faltam.add(id);
        }
        if (faltam.isEmpty()) return;
        for (T local : seguro(falhas, "ids locais", () -> buscar.apply(faltam))) {
            noBanco.put(tmdbId.apply(local), local);
        }
    }

    private static void adicionarGrupo(List<GrupoRanqueado> grupos, Type tipo, List<Achado> achados,
                                       Function<Achado, Object> item) {
        List<Hit> resultados = new ArrayList<>();
        double melhorPontuacao = 0;
        for (Achado achado : achados) {
            Object dto = item.apply(achado);
            if (dto != null) {
                if (resultados.isEmpty()) melhorPontuacao = achado.pontuacao();
                resultados.add(new Hit(arredondar(achado.nota()), achado.via(), dto));
            }
        }
        if (!resultados.isEmpty()) {
            grupos.add(new GrupoRanqueado(new Group(tipo, resultados.getFirst().relevance(), resultados), melhorPontuacao));
        }
    }

    private static MovieSearchResultDTO filme(Titulo titulo, Movie local, String outroNome) {
        return new MovieSearchResultDTO(titulo.tmdbId(), titulo.nome(), titulo.ano(), titulo.posterPath(),
                titulo.overview(), titulo.nota(), local, outroNome);
    }

    private static SeriesSearchResultDTO serie(Titulo titulo, Series local, String outroNome) {
        return new SeriesSearchResultDTO(local == null ? null : local.getId(), local == null ? null : local.getSlug(),
                titulo.tmdbId(), titulo.nome(), titulo.ano(), titulo.posterPath(), titulo.overview(), titulo.nota(),
                outroNome);
    }

    /** o nome pelo qual o título foi achado, se não é o que mostramos; quem veio por relação não diz */
    private static String outroNome(String busca, Achado achado, Map<Long, List<String>> nomes) {
        if (achado.via() != null) return null;
        return Relevancia.outroNome(busca, ((Titulo) achado.fonte()).nome(), nomes.get((Long) achado.chave()));
    }

    /** junta os nomes de um título vindos de cada fonte (TMDB e banco), sem repetir; devolve todos */
    private static List<String> nomes(Map<Long, List<String>> nomes, Long tmdbId, List<String> novos) {
        LinkedHashSet<String> todos = new LinkedHashSet<>(nomes.getOrDefault(tmdbId, List.of()));
        for (String nome : novos) if (nome != null) todos.add(nome);
        List<String> lista = List.copyOf(todos);
        nomes.put(tmdbId, lista);
        return lista;
    }

    private static List<String> comOutros(String nome, List<String> outros) {
        List<String> todos = new ArrayList<>();
        todos.add(nome);
        if (outros != null) todos.addAll(outros);
        return todos;
    }

    private static Titulo titulo(Movie filme) {
        return new Titulo(filme.getTmdbId(), filme.getTitle(), filme.getReleaseYear(), filme.getPosterPath(),
                filme.getOverview(), filme.getRating());
    }

    private static Titulo titulo(Series serie) {
        return new Titulo(serie.getTmdbId(), serie.getName(), serie.getFirstAirYear(), serie.getPosterPath(),
                serie.getOverview(), serie.getRating());
    }

    private static List<Achado> limitar(List<Achado> achados, int limite) {
        return achados.subList(0, Math.min(limite, achados.size()));
    }

    private static double arredondar(double nota) {
        return Math.round(nota * 1000) / 1000.0;
    }

    // cada fonte é independente: uma que falhe (o TMDB fora, o orçamento de chamadas estourado) não
    // derruba a busca, que fica com o que as outras trouxeram
    private static <T> List<T> seguro(Falhas falhas, String fonte, Callable<List<T>> consulta) {
        try {
            return Objects.requireNonNullElse(consulta.call(), List.of());
        } catch (Exception e) {
            falhas.fontes.add(fonte);
            log.warn("Busca global sem {}: {}", fonte, e.getMessage());
            return List.of();
        }
    }

    private static <T> List<T> esperar(Falhas falhas, String fonte, Future<List<T>> pendente) {
        List<T> resultado = esperarUm(falhas, fonte, pendente);
        return resultado == null ? List.of() : resultado;
    }

    private static <T> T esperarUm(Falhas falhas, String fonte, Future<T> pendente) {
        try {
            return pendente.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            falhas.fontes.add(fonte);
            return null;
        } catch (Exception e) {
            falhas.fontes.add(fonte);
            log.warn("Busca global sem {}: {}", fonte, e.getCause() == null ? e.getMessage() : e.getCause().getMessage());
            return null;
        }
    }
}

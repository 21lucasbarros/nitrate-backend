package com.lucasbarros.nitrate.tmdb;

import com.lucasbarros.nitrate.entities.*;
import com.lucasbarros.nitrate.repositories.*;
import com.lucasbarros.nitrate.services.FranchiseService;
import com.lucasbarros.nitrate.services.MovieSlugService;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import com.lucasbarros.nitrate.tmdb.dto.*;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class TmdbImportService {

    @Autowired private TmdbClient tmdbClient;
    @Autowired private MovieRepository movieRepository;
    @Autowired private DirectorRepository directorRepository;
    @Autowired private ActorRepository actorRepository;
    @Autowired private GenreRepository genreRepository;
    @Autowired private FranchiseRepository franchiseRepository;
    @Autowired private KeywordRepository keywordRepository;
    @Autowired private MovieSlugService movieSlugService;
    @Autowired private FranchiseService franchiseService;

    private Map<String, Director> diretoresCache = new Hashtable<>();
    private Map<String, Actor> atoresCache = new ConcurrentHashMap<>();
    private Map<String, Genre> generosCache = new ConcurrentHashMap<>();
    private Map<Long, Franchise> franquiasCache = new ConcurrentHashMap<>();
    private Map<Long, Keyword> keywordsCache = new ConcurrentHashMap<>();

    private static final int MAX_ATORES_POR_FILME = 8;
    private static final int MAX_KEYWORDS_POR_FILME = 15;
    private static final Set<String> KEYWORDS_RUIDO = Set.of(
            "aftercreditsstinger", "duringcreditsstinger", "3d", "imax", "remake", "sequel"
    );

    @Transactional
    public int importarFilmesPopulares(int paginas) {
        int totalImportado = 0;

        for (int pagina = 1; pagina <= paginas; pagina++) {
            TmdbPopularResponseDTO popular = tmdbClient.buscarFilmesPopulares(pagina);

            for (TmdbMovieSummaryDTO resumo : popular.getResults()) {
                if (movieRepository.existsByTmdbId(resumo.getId())) {
                    continue;
                }
                try {
                    importarFilme(resumo.getId());
                    totalImportado++;
                } catch (ResourceNotFoundException e) {
                    // adulto: fica de fora, e a importação segue com os outros
                }
            }
        }
        return totalImportado;
    }

    // devolve o filme do banco ou importa do TMDB se ainda não existir
    @Transactional
    public Movie obterOuImportar(Long tmdbId) {
        return movieRepository.findByTmdbId(tmdbId).orElseGet(() -> importarFilme(tmdbId));
    }

    private Movie importarFilme(Long tmdbId) {
        TmdbMovieDetailDTO detalhe = tmdbClient.buscarDetalhesComCreditos(tmdbId);
        // conteúdo adulto não entra no catálogo (as buscas já pedem include_adult=false, mas um id
        // pode chegar direto por /movies/tmdb/{id}, pela importação do Letterboxd ou pelo grafo)
        if (detalhe.isAdult()) throw new ResourceNotFoundException("Filme não encontrado no TMDB. Id: " + tmdbId);

        Director diretor = extrairDiretor(detalhe);
        Franchise franquia = extrairFranquia(detalhe);

        Movie filme = new Movie();
        filme.setTmdbId(detalhe.getId());
        filme.setTitle(detalhe.getTitle());
        filme.setOverview(detalhe.getOverview());
        filme.setPosterPath(detalhe.getPosterPath());
        filme.setRating(detalhe.getVoteAverage());
        filme.setVoteCount(detalhe.getVoteCount());
        filme.setPopularity(detalhe.getPopularity());
        filme.setOriginalLanguage(detalhe.getOriginalLanguage());
        filme.setRuntime(detalhe.getRuntime() != null && detalhe.getRuntime() > 0 ? detalhe.getRuntime() : null);
        filme.setQualityPrior(Movie.calcularQualityPrior(detalhe.getVoteAverage(), detalhe.getVoteCount()));
        filme.setSimDirty(true);
        filme.setReleaseYear(extrairAno(detalhe.getReleaseDate()));
        filme.setReleaseDate(extrairData(detalhe.getReleaseDate()));
        filme.setDirector(diretor);
        filme.setFranchise(franquia);
        movieSlugService.atribuir(filme);

        for (TmdbGenreDTO generoTmdb : detalhe.getGenres()) {
            filme.getGenres().add(obterOuCriarGenero(generoTmdb.getName()));
        }
        adicionarKeywords(filme, detalhe);

        filme = movieRepository.save(filme);
        adicionarElenco(filme, detalhe);
        return movieRepository.save(filme);
    }

    private Director extrairDiretor(TmdbMovieDetailDTO detalhe) {
        if (detalhe.getCredits() == null) return null;

        for (TmdbCrewMemberDTO membroDaEquipe : detalhe.getCredits().getCrew()) {
            if ("Director".equals(membroDaEquipe.getJob())) {
                return obterOuCriarDiretor(membroDaEquipe.getName(), membroDaEquipe.getId());
            }
        }
        return null;
    }

    // primeiro o catálogo: a franquia da coleção do filme, ou a que o lista como avulso (Rogue One →
    // Star Wars, Doutor Estranho → MCU); fora dele, a franquia da coleção do TMDB
    private Franchise extrairFranquia(TmdbMovieDetailDTO detalhe) {
        TmdbCollectionDTO colecao = detalhe.getBelongsToCollection();
        Long doCatalogo = FranchiseService.franquiaNoCatalogo(colecao == null ? null : colecao.getId(), detalhe.getId());
        if (doCatalogo != null) {
            Optional<Franchise> franquia = franchiseRepository.findFirstByTmdbCollectionId(doCatalogo);
            if (franquia.isPresent()) return franquia.get();
        }
        return colecao == null ? null : obterOuCriarFranquia(colecao);
    }

    private Integer extrairAno(String releaseDate) {
        if (releaseDate == null || releaseDate.length() < 4) return null;
        return Integer.parseInt(releaseDate.substring(0, 4));
    }

    /** "2026-05-01" do TMDB; vazio ou fora do formato = sem data (filme ainda sem estreia marcada) */
    public static LocalDate extrairData(String releaseDate) {
        if (releaseDate == null || releaseDate.length() < 10) return null;
        try {
            return LocalDate.parse(releaseDate.substring(0, 10));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private void adicionarElenco(Movie filme, TmdbMovieDetailDTO detalhe) {
        if (detalhe.getCredits() == null) return;

        int quantidade = Math.min(MAX_ATORES_POR_FILME, detalhe.getCredits().getCast().size());

        for (int i = 0; i < quantidade; i++) {
            TmdbCastMemberDTO membro = detalhe.getCredits().getCast().get(i);
            RoleType papel = definirPapel(membro.getOrder());

            Actor ator = obterOuCriarAtor(membro.getName(), membro.getId());
            filme.getCast().add(new MovieCast(filme, ator, papel));
        }
    }

    private RoleType definirPapel(Integer ordem) {
        if (ordem == null) return RoleType.CAMEO;
        if (ordem <= 2) return RoleType.PROTAGONIST;
        if (ordem <= 6) return RoleType.SUPPORTING;
        return RoleType.CAMEO;
    }

    @Transactional
    public boolean enriquecerMetadadosPorId(Long movieId, TmdbMovieDetailDTO detalhe) {
        if (movieId == null || detalhe == null) return false;
        Movie filme = movieRepository.findById(movieId).orElse(null);
        if (filme == null) return false;
        enriquecerMetadados(filme, detalhe);
        return true;
    }

    public void enriquecerMetadados(Movie filme, TmdbMovieDetailDTO detalhe) {
        if (detalhe == null) return;
        filme.setRating(detalhe.getVoteAverage());
        filme.setVoteCount(detalhe.getVoteCount());
        filme.setPopularity(detalhe.getPopularity());
        if (detalhe.getOriginalLanguage() != null && !detalhe.getOriginalLanguage().isBlank()) {
            filme.setOriginalLanguage(detalhe.getOriginalLanguage());
        }
        if (detalhe.getRuntime() != null && detalhe.getRuntime() > 0) {
            filme.setRuntime(detalhe.getRuntime());
        }
        filme.setQualityPrior(Movie.calcularQualityPrior(detalhe.getVoteAverage(), detalhe.getVoteCount()));
        filme.setSimDirty(true);

        if (detalhe.getCredits() != null) {
            if (filme.getDirector() != null && filme.getDirector().getTmdbId() == null) {
                for (TmdbCrewMemberDTO membro : detalhe.getCredits().getCrew()) {
                    if ("Director".equals(membro.getJob()) && membro.getId() != null
                            && filme.getDirector().getName().equalsIgnoreCase(membro.getName())) {
                        filme.getDirector().setTmdbId(membro.getId());
                        directorRepository.save(filme.getDirector());
                        break;
                    }
                }
            }
            Map<String, Long> tmdbIdPorAtor = new HashMap<>();
            for (TmdbCastMemberDTO c : detalhe.getCredits().getCast()) {
                if (c.getName() != null && c.getId() != null) {
                    tmdbIdPorAtor.putIfAbsent(c.getName().toLowerCase(Locale.ROOT), c.getId());
                }
            }
            for (MovieCast mc : filme.getCast()) {
                if (mc.getActor() != null && mc.getActor().getTmdbId() == null && mc.getActor().getName() != null) {
                    Long tid = tmdbIdPorAtor.get(mc.getActor().getName().toLowerCase(Locale.ROOT));
                    if (tid != null) {
                        mc.getActor().setTmdbId(tid);
                        actorRepository.save(mc.getActor());
                    }
                }
            }
        }
        adicionarKeywords(filme, detalhe);
        movieRepository.save(filme);
    }

    private void adicionarKeywords(Movie filme, TmdbMovieDetailDTO detalhe) {
        if (detalhe.getKeywords() == null || detalhe.getKeywords().getKeywords() == null) return;
        int adicionadas = 0;
        for (TmdbKeywordDTO kw : detalhe.getKeywords().getKeywords()) {
            if (adicionadas >= MAX_KEYWORDS_POR_FILME) break;
            if (kw.getId() == null || kw.getName() == null || kw.getName().isBlank()) continue;
            String nome = kw.getName().trim();
            if (nome.length() > 120) nome = nome.substring(0, 120);
            if (KEYWORDS_RUIDO.contains(nome.toLowerCase(Locale.ROOT))) continue;
            filme.getKeywords().add(obterOuCriarKeyword(kw.getId(), nome));
            adicionadas++;
        }
    }

    private Keyword obterOuCriarKeyword(Long tmdbId, String nome) {
        Keyword cached = keywordsCache.get(tmdbId);
        if (cached != null) return cached;
        Keyword kw = keywordRepository.findByTmdbId(tmdbId).orElseGet(() -> {
            keywordRepository.inserirSeAusente(tmdbId, nome);
            return keywordRepository.findByTmdbId(tmdbId)
                    .orElseGet(() -> keywordRepository.save(new Keyword(tmdbId, nome)));
        });
        keywordsCache.put(tmdbId, kw);
        return kw;
    }

    private Director obterOuCriarDiretor(String nome, Long tmdbId) {
        Director cached = diretoresCache.get(nome);
        if (cached != null) {
            if (cached.getTmdbId() == null && tmdbId != null) {
                cached.setTmdbId(tmdbId);
                directorRepository.save(cached);
            }
            return cached;
        }
        Director d = directorRepository.findByName(nome).orElseGet(() -> {
            Director novo = new Director(nome);
            novo.setTmdbId(tmdbId);
            return directorRepository.save(novo);
        });
        if (d.getTmdbId() == null && tmdbId != null) {
            d.setTmdbId(tmdbId);
            d = directorRepository.save(d);
        }
        diretoresCache.put(nome, d);
        return d;
    }

    private Actor obterOuCriarAtor(String nome, Long tmdbId) {
        Actor cached = atoresCache.get(nome);
        if (cached != null) {
            if (cached.getTmdbId() == null && tmdbId != null) {
                cached.setTmdbId(tmdbId);
                actorRepository.save(cached);
            }
            return cached;
        }
        Actor a = actorRepository.findByName(nome).orElseGet(() -> {
            Actor novo = new Actor(nome);
            novo.setTmdbId(tmdbId);
            return actorRepository.save(novo);
        });
        if (a.getTmdbId() == null && tmdbId != null) {
            a.setTmdbId(tmdbId);
            a = actorRepository.save(a);
        }
        atoresCache.put(nome, a);
        return a;
    }

    private Genre obterOuCriarGenero(String nome) {
        if (generosCache.containsKey(nome)) return generosCache.get(nome);
        Genre g = genreRepository.findByName(nome).orElseGet(() -> genreRepository.save(new Genre(nome)));
        generosCache.put(nome, g);
        return g;
    }

    // pelo id da coleção (o nome pode ter mudado: as do catálogo levam o nome dele); franquia nova já
    // sai com o id da coleção e o endereço da página
    private Franchise obterOuCriarFranquia(TmdbCollectionDTO colecao) {
        String nome = colecao.getName();
        if (franquiasCache.containsKey(colecao.getId())) return franquiasCache.get(colecao.getId());
        Franchise f = franchiseRepository.findFirstByTmdbCollectionId(colecao.getId())
                .or(() -> franchiseRepository.findByName(nome))
                .orElseGet(() -> {
                    Franchise nova = franchiseRepository.save(new Franchise(nome));
                    nova.setTmdbCollectionId(colecao.getId());
                    franchiseService.atribuirSlug(nova);
                    return franchiseRepository.save(nova);
                });
        franquiasCache.put(colecao.getId(), f);
        return f;
    }
}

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
import java.util.Map;
import java.util.Optional;

@Service
public class TmdbImportService {

    @Autowired private TmdbClient tmdbClient;
    @Autowired private MovieRepository movieRepository;
    @Autowired private DirectorRepository directorRepository;
    @Autowired private ActorRepository actorRepository;
    @Autowired private GenreRepository genreRepository;
    @Autowired private FranchiseRepository franchiseRepository;
    @Autowired private MovieSlugService movieSlugService;
    @Autowired private FranchiseService franchiseService;

    private Map<String, Director> diretoresCache = new Hashtable<>();
    private Map<String, Actor> atoresCache = new HashMap<>();
    private Map<String, Genre> generosCache = new HashMap<>();
    private Map<String, Franchise> franquiasCache = new HashMap<>();

    private static final int MAX_ATORES_POR_FILME = 8;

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
        filme.setReleaseYear(extrairAno(detalhe.getReleaseDate()));
        filme.setReleaseDate(extrairData(detalhe.getReleaseDate()));
        filme.setDirector(diretor);
        filme.setFranchise(franquia);
        movieSlugService.atribuir(filme);

        for (TmdbGenreDTO generoTmdb : detalhe.getGenres()) {
            filme.getGenres().add(obterOuCriarGenero(generoTmdb.getName()));
        }

        filme = movieRepository.save(filme);
        adicionarElenco(filme, detalhe);
        return movieRepository.save(filme);
    }

    private Director extrairDiretor(TmdbMovieDetailDTO detalhe) {
        if (detalhe.getCredits() == null) return null;

        for (TmdbCrewMemberDTO membroDaEquipe : detalhe.getCredits().getCrew()) {
            if ("Director".equals(membroDaEquipe.getJob())) {
                return obterOuCriarDiretor(membroDaEquipe.getName());
            }
        }
        return null;
    }

    // o filme de uma franquia montada (MCU, DCU) é dela, mesmo com a sub-coleção do TMDB; o sem
    // coleção pode ser um avulso juntado a uma saga (Rogue One → Star Wars)
    private Franchise extrairFranquia(TmdbMovieDetailDTO detalhe) {
        Long montada = FranchiseService.montadaDoFilme(detalhe.getId());
        if (montada != null) {
            Franchise franquia = franchiseRepository.findFirstByTmdbCollectionId(montada).orElse(null);
            if (franquia != null) return franquia;
        }
        if (detalhe.getBelongsToCollection() == null) {
            Long colecao = FranchiseService.colecaoDoFilmeAvulso(detalhe.getId());
            return colecao == null ? null : franchiseRepository.findFirstByTmdbCollectionId(colecao).orElse(null);
        }
        return obterOuCriarFranquia(detalhe.getBelongsToCollection());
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

            Actor ator = obterOuCriarAtor(membro.getName());
            filme.getCast().add(new MovieCast(filme, ator, papel));
        }
    }

    private RoleType definirPapel(Integer ordem) {
        if (ordem == null) return RoleType.CAMEO;
        if (ordem <= 2) return RoleType.PROTAGONIST;
        if (ordem <= 6) return RoleType.SUPPORTING;
        return RoleType.CAMEO;
    }

    private Director obterOuCriarDiretor(String nome) {
        if (diretoresCache.containsKey(nome)) return diretoresCache.get(nome);
        Director d = directorRepository.findByName(nome).orElseGet(() -> directorRepository.save(new Director(nome)));
        diretoresCache.put(nome, d);
        return d;
    }

    private Actor obterOuCriarAtor(String nome) {
        if (atoresCache.containsKey(nome)) return atoresCache.get(nome);
        Actor a = actorRepository.findByName(nome).orElseGet(() -> actorRepository.save(new Actor(nome)));
        atoresCache.put(nome, a);
        return a;
    }

    private Genre obterOuCriarGenero(String nome) {
        if (generosCache.containsKey(nome)) return generosCache.get(nome);
        Genre g = genreRepository.findByName(nome).orElseGet(() -> genreRepository.save(new Genre(nome)));
        generosCache.put(nome, g);
        return g;
    }

    // franquia nova já sai com o id da coleção e o endereço da página; a de uma coleção juntada a
    // outra (Alien: Romulus) é a principal, se ela já existe
    private Franchise obterOuCriarFranquia(TmdbCollectionDTO colecao) {
        String nome = colecao.getName();
        if (franquiasCache.containsKey(nome)) return franquiasCache.get(nome);
        Long principal = FranchiseService.colecaoPrincipal(colecao.getId());
        Optional<Franchise> juntada = principal == null ? Optional.empty() : franchiseRepository.findFirstByTmdbCollectionId(principal);
        Franchise f = juntada.or(() -> franchiseRepository.findByName(nome)).orElseGet(() -> {
            Franchise nova = franchiseRepository.save(new Franchise(nome));
            nova.setTmdbCollectionId(colecao.getId());
            franchiseService.atribuirSlug(nova);
            return franchiseRepository.save(nova);
        });
        franquiasCache.put(nome, f);
        return f;
    }
}

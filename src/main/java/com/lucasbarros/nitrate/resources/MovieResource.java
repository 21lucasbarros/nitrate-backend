package com.lucasbarros.nitrate.resources;

import com.lucasbarros.nitrate.dto.DiscoveryResponseDTO;
import com.lucasbarros.nitrate.dto.MovieBackdropsDTO;
import com.lucasbarros.nitrate.dto.MovieCreditsDTO;
import com.lucasbarros.nitrate.dto.MovieSceneDTO;
import com.lucasbarros.nitrate.dto.MovieDTO;
import com.lucasbarros.nitrate.dto.PostersDTO;
import com.lucasbarros.nitrate.dto.MovieSearchResultDTO;
import com.lucasbarros.nitrate.dto.MovieStatsDTO;
import com.lucasbarros.nitrate.dto.PageDTO;
import com.lucasbarros.nitrate.dto.RottenTomatoesDTO;
import com.lucasbarros.nitrate.dto.WatchProvidersDTO;
import com.lucasbarros.nitrate.dto.ReviewDTO;
import com.lucasbarros.nitrate.security.CustomUserDetails;
import com.lucasbarros.nitrate.services.BlockService;
import com.lucasbarros.nitrate.services.CatalogoFiltro;
import com.lucasbarros.nitrate.services.DiscoveryService;
import com.lucasbarros.nitrate.services.MovieService;
import com.lucasbarros.nitrate.services.PosterService;
import com.lucasbarros.nitrate.services.ProfileCoverService;
import com.lucasbarros.nitrate.services.ReviewService;
import com.lucasbarros.nitrate.services.RottenTomatoesService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.text.Normalizer;
import java.util.List;

@RestController
@RequestMapping(value = "/movies")
public class MovieResource {

    @Autowired
    private MovieService movieService;

    @Autowired
    private ReviewService reviewService;

    @Autowired
    private ProfileCoverService profileCoverService;

    @Autowired
    private PosterService posterService;

    @Autowired
    private RottenTomatoesService rottenTomatoesService;

    @Autowired
    private BlockService blockService;

    @Autowired
    private DiscoveryService discoveryService;

    @GetMapping(value = "/discover")
    public DiscoveryResponseDTO descobrir(@AuthenticationPrincipal CustomUserDetails principal,
                                          @RequestParam(defaultValue = "all") String tab,
                                          @RequestParam(defaultValue = "0") int seed,
                                          @RequestParam(required = false) List<Long> excludeIds) {
        return discoveryService.descobrir(
                principal == null ? null : principal.getUser(), tab, seed, excludeIds);
    }

    @GetMapping(value = "/catalog")
    public PageDTO<MovieDTO> catalogo(@RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "48") int size,
                                      @RequestParam(required = false) List<String> genre,
                                      @RequestParam(required = false) Double minTmdb,
                                      @RequestParam(required = false) Double minNitrate,
                                      @RequestParam(required = false) String sort) {
        return movieService.catalogo(page, size, CatalogoFiltro.de(genre, minTmdb, minNitrate, sort));
    }

    @GetMapping(value = "/genres")
    public List<String> generos() {
        return movieService.generos();
    }

    // descoberta pela comunidade (literais: têm prioridade sobre /{id})
    @GetMapping(value = "/community/trending")
    public List<MovieDTO> emAlta() {
        return movieService.emAltaNaComunidade();
    }

    @GetMapping(value = "/community/top-rated")
    public List<MovieDTO> maisBemAvaliados() {
        return movieService.maisBemAvaliadosPelaComunidade();
    }

    @GetMapping(value = "/{id}")
    public MovieDTO buscarPorId(@PathVariable Long id) {
        return movieService.buscarPorId(id);
    }

    @GetMapping(value = "/{id}/reviews")
    public List<ReviewDTO> reviews(@AuthenticationPrincipal CustomUserDetails principal, @PathVariable Long id) {
        // com token, sem as reviews de quem está bloqueado com quem vê
        return blockService.filtrar(reviewService.doFilme(id), principal == null ? null : principal.getUser(), r -> r.getUser().getUsername());
    }

    @GetMapping(value = "/search")
    public List<MovieSearchResultDTO> pesquisar(@RequestParam(defaultValue = "") String q) {
        return movieService.pesquisar(Normalizer.normalize(q, Normalizer.Form.NFC));
    }

    // abre um filme do TMDB: importa pro banco na primeira vez (dentro do limite da conta ou do
    // orçamento sem login; 429 IMPORTACAO_LIMITADA fora dele) e devolve o filme local
    @GetMapping(value = "/tmdb/{tmdbId}")
    public MovieDTO obterPorTmdbId(@PathVariable Long tmdbId) {
        Long id = movieService.obterOuImportarIdParaVisita(tmdbId);
        return movieService.buscarPorId(id);
    }

    // o filme do TMDB só se já estiver no catálogo (404 se não): nunca importa. Fora de /movies/tmdb/
    // para não entrar na cota de importação do RateLimitFilter, que o servidor do Next divide entre todos
    @GetMapping(value = "/lookup/tmdb/{tmdbId}")
    public MovieDTO consultarPorTmdbId(@PathVariable Long tmdbId) {
        return movieService.consultarPorTmdbId(tmdbId);
    }

    /** cenas de qualquer filme do TMDB (importado ou não), para escolher o fundo do perfil */
    @GetMapping(value = "/tmdb/{tmdbId}/backdrops")
    public MovieBackdropsDTO cenas(@PathVariable Long tmdbId) {
        return profileCoverService.cenas(tmdbId);
    }

    /** a cena de fundo automática de um filme do TMDB (o topo da página de uma pessoa) */
    @GetMapping(value = "/tmdb/{tmdbId}/scene")
    public MovieSceneDTO cena(@PathVariable Long tmdbId) {
        return profileCoverService.cena(tmdbId);
    }

    /** pôsteres do filme no TMDB, para escolher o que aparece nas reviews de quem registrou */
    @GetMapping(value = "/{id}/posters")
    public PostersDTO posteres(@PathVariable Long id) {
        return posterService.doFilme(id);
    }

    @GetMapping(value = "/slug/{slug}")
    public MovieDTO buscarPorSlug(@PathVariable String slug) {
        return movieService.buscarPorSlug(slug);
    }

    @GetMapping(value = "/{id}/credits")
    public MovieCreditsDTO creditos(@PathVariable Long id) {
        return movieService.creditos(id);
    }

    @GetMapping(value = "/{id}/stats")
    public MovieStatsDTO estatisticas(@PathVariable Long id) {
        return movieService.estatisticas(id);
    }

    @GetMapping(value = "/{id}/watch-providers")
    public WatchProvidersDTO ondeAssistir(@PathVariable Long id) {
        return movieService.ondeAssistir(id);
    }

    @GetMapping(value = "/{id}/rotten-tomatoes")
    public RottenTomatoesDTO rottenTomatoes(@PathVariable Long id) {
        return rottenTomatoesService.doFilme(id);
    }
}

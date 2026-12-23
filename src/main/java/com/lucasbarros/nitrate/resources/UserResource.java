package com.lucasbarros.nitrate.resources;

import com.lucasbarros.nitrate.dto.AccountDeletionDTO;
import com.lucasbarros.nitrate.dto.DiaryEntryDTO;
import com.lucasbarros.nitrate.dto.AchievementDTO;
import com.lucasbarros.nitrate.dto.FranchiseProgressDTO;
import com.lucasbarros.nitrate.dto.AchievementVisibilityDTO;
import com.lucasbarros.nitrate.dto.RelicsVisibilityDTO;
import com.lucasbarros.nitrate.dto.PersonProgressDTO;
import com.lucasbarros.nitrate.dto.AccountExportDTO;
import com.lucasbarros.nitrate.dto.MoviePosterDTO;
import com.lucasbarros.nitrate.dto.MoviePosterRequestDTO;
import com.lucasbarros.nitrate.dto.AuthResponseDTO;
import com.lucasbarros.nitrate.dto.EmailChangeDTO;
import com.lucasbarros.nitrate.dto.FavoritePeopleDTO;
import com.lucasbarros.nitrate.dto.FavoritePeopleRequestDTO;
import com.lucasbarros.nitrate.dto.FilmDTO;
import com.lucasbarros.nitrate.dto.FavoritePersonDTO;
import com.lucasbarros.nitrate.dto.FavoritesRequestDTO;
import com.lucasbarros.nitrate.entities.FavoritePerson;
import com.lucasbarros.nitrate.dto.ActivityDTO;
import com.lucasbarros.nitrate.dto.ActivityPageDTO;
import com.lucasbarros.nitrate.dto.MovieDTO;
import com.lucasbarros.nitrate.dto.MovieListDTO;
import com.lucasbarros.nitrate.dto.MessageDTO;
import com.lucasbarros.nitrate.dto.MovieUserStateDTO;
import com.lucasbarros.nitrate.dto.NotificationDTO;
import com.lucasbarros.nitrate.dto.NotificationIdsDTO;
import com.lucasbarros.nitrate.dto.PageDTO;
import com.lucasbarros.nitrate.dto.PasswordChangeDTO;
import com.lucasbarros.nitrate.dto.AnnualRetrospectiveDTO;
import com.lucasbarros.nitrate.dto.ProfileCoverRequestDTO;
import com.lucasbarros.nitrate.dto.ProfileUpdateDTO;
import com.lucasbarros.nitrate.dto.RecommendationResultDTO;
import com.lucasbarros.nitrate.dto.RetrospectiveDTO;
import com.lucasbarros.nitrate.dto.ReviewDTO;
import com.lucasbarros.nitrate.dto.SimilarUserDTO;
import com.lucasbarros.nitrate.dto.UserProfileDTO;
import com.lucasbarros.nitrate.dto.UserSummaryDTO;
import com.lucasbarros.nitrate.dto.WatchlistItemDTO;
import com.lucasbarros.nitrate.security.CustomUserDetails;
import com.lucasbarros.nitrate.security.JwtAuthenticationFilter;
import com.lucasbarros.nitrate.security.JwtService;
import com.lucasbarros.nitrate.security.SessaoCookie;
import com.lucasbarros.nitrate.services.AccountService;
import com.lucasbarros.nitrate.services.AchievementService;
import com.lucasbarros.nitrate.services.AvatarService;
import com.lucasbarros.nitrate.services.BlockService;
import com.lucasbarros.nitrate.services.FavoritePeopleService;
import com.lucasbarros.nitrate.services.MoviePosterService;
import com.lucasbarros.nitrate.services.FriendsService;
import com.lucasbarros.nitrate.services.ListSocialService;
import com.lucasbarros.nitrate.services.MovieListService;
import com.lucasbarros.nitrate.services.NotificationService;
import com.lucasbarros.nitrate.services.ProfileCoverService;
import com.lucasbarros.nitrate.services.RecommendationService;
import com.lucasbarros.nitrate.services.RetrospectiveService;
import com.lucasbarros.nitrate.services.MovieActivityService;
import com.lucasbarros.nitrate.services.SocialService;
import com.lucasbarros.nitrate.services.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.text.Normalizer;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/users")
public class UserResource {

    @Autowired
    private UserService userService;

    @Autowired
    private RecommendationService recommendationService;

    @Autowired
    private RetrospectiveService retrospectiveService;

    @Autowired
    private SocialService socialService;

    @Autowired
    private AccountService accountService;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private MovieListService movieListService;

    @Autowired
    private ListSocialService listSocialService;

    @Autowired
    private FriendsService friendsService;

    @Autowired
    private MovieActivityService movieActivityService;

    @Autowired
    private FavoritePeopleService favoritePeopleService;

    @Autowired
    private MoviePosterService moviePosterService;

    @Autowired
    private AvatarService avatarService;

    @Autowired
    private ProfileCoverService profileCoverService;

    @Autowired
    private AchievementService achievementService;

    @Autowired
    private BlockService blockService;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private SessaoCookie sessaoCookie;

    @GetMapping("/me")
    public UserProfileDTO me(@AuthenticationPrincipal CustomUserDetails principal) {
        return userService.perfil(principal.getUser());
    }

    @PutMapping("/me/profile")
    public UserProfileDTO atualizarPerfil(@AuthenticationPrincipal CustomUserDetails principal,
                                          @RequestBody ProfileUpdateDTO request) {
        return accountService.atualizarPerfil(principal.getUser(), request);
    }

    /**
     * Devolve um token novo: os anteriores, inclusive o desta requisição, deixam de valer. Quem usa a
     * sessão em cookie (o site) recebe o cookie novo; com X-Nitrate-Client: web, sem o token no corpo.
     */
    @PutMapping("/me/password")
    public AuthResponseDTO trocarSenha(@AuthenticationPrincipal CustomUserDetails principal,
                                       @RequestBody PasswordChangeDTO request,
                                       HttpServletRequest http, HttpServletResponse resposta) {
        AuthResponseDTO sessao = accountService.trocarSenha(principal.getUser(), request, lembrar(http));
        boolean web = SessaoCookie.clienteWeb(http);
        if (web || JwtAuthenticationFilter.ORIGEM_COOKIE.equals(http.getAttribute(JwtAuthenticationFilter.ORIGEM))) {
            resposta.addHeader(HttpHeaders.SET_COOKIE, sessaoCookie.criar(sessao.getToken()).toString());
        }
        return web ? sessao.semToken() : sessao;
    }

    /**
     * Pede a troca do e-mail: o link vai para o endereço novo, e o e-mail da conta só muda quando
     * ele for aberto (POST /auth/confirm-email-change). 202 também quando o endereço já tem conta.
     */
    @PutMapping("/me/email")
    public ResponseEntity<MessageDTO> trocarEmail(@AuthenticationPrincipal CustomUserDetails principal,
                                                  @RequestBody EmailChangeDTO request) {
        accountService.trocarEmail(principal.getUser(), request);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new MessageDTO("Enviamos um link de confirmação para o novo endereço."));
    }

    /** o token novo da troca de senha dura o mesmo que o desta requisição (do header ou do cookie) */
    private boolean lembrar(HttpServletRequest http) {
        String token = SessaoCookie.token(http);
        return token != null && jwtService.lembrar(token);
    }

    // fundo do topo do perfil: uma cena de filme (as opções vêm de /movies/tmdb/{tmdbId}/backdrops)
    @PutMapping("/me/cover")
    public UserProfileDTO trocarFundo(@AuthenticationPrincipal CustomUserDetails principal,
                                      @RequestBody ProfileCoverRequestDTO request) {
        return profileCoverService.salvar(principal.getUser(), request);
    }

    @DeleteMapping("/me/cover")
    public UserProfileDTO removerFundo(@AuthenticationPrincipal CustomUserDetails principal) {
        return profileCoverService.remover(principal.getUser());
    }

    // foto de perfil: multipart com o campo "file" (JPG ou PNG); o servidor recorta e reduz
    @PutMapping(value = "/me/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public UserProfileDTO trocarFoto(@AuthenticationPrincipal CustomUserDetails principal,
                                     @RequestParam("file") MultipartFile file) {
        return avatarService.salvar(principal.getUser(), file);
    }

    @DeleteMapping("/me/avatar")
    public UserProfileDTO removerFoto(@AuthenticationPrincipal CustomUserDetails principal) {
        return avatarService.remover(principal.getUser());
    }

    // LGPD: cópia dos dados (acesso/portabilidade) e exclusão definitiva da conta
    @GetMapping("/me/export")
    public AccountExportDTO exportar(@AuthenticationPrincipal CustomUserDetails principal) {
        return accountService.exportar(principal.getUser());
    }

    @DeleteMapping("/me")
    public ResponseEntity<Void> excluirConta(@AuthenticationPrincipal CustomUserDetails principal,
                                             @RequestBody AccountDeletionDTO request) {
        accountService.excluirConta(principal.getUser(), request.password());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me/notifications")
    public List<NotificationDTO> notificacoes(@AuthenticationPrincipal CustomUserDetails principal) {
        return notificationService.listar(principal.getUser());
    }

    @GetMapping("/me/notifications/unread-count")
    public Map<String, Long> notificacoesNaoLidas(@AuthenticationPrincipal CustomUserDetails principal) {
        return Map.of("count", notificationService.naoLidas(principal.getUser()));
    }

    @PostMapping("/me/notifications/read")
    public ResponseEntity<Void> marcarNotificacoesComoLidas(@AuthenticationPrincipal CustomUserDetails principal) {
        notificationService.marcarTodasComoLidas(principal.getUser());
        return ResponseEntity.noContent().build();
    }

    // o X de cada notificação e o Limpar de uma categoria
    @PostMapping("/me/notifications/dismiss")
    public ResponseEntity<Void> dispensarNotificacoes(@AuthenticationPrincipal CustomUserDetails principal,
                                                      @RequestBody NotificationIdsDTO request) {
        notificationService.dispensar(principal.getUser(), request.ids());
        return ResponseEntity.noContent().build();
    }

    // Limpar tudo: inclusive as antigas que não cabem na lista do sino
    @DeleteMapping("/me/notifications")
    public ResponseEntity<Void> dispensarTodasNotificacoes(@AuthenticationPrincipal CustomUserDetails principal) {
        notificationService.dispensarTodas(principal.getUser());
        return ResponseEntity.noContent().build();
    }

    // o Desfazer do sino
    @PostMapping("/me/notifications/restore")
    public ResponseEntity<Void> restaurarNotificacoes(@AuthenticationPrincipal CustomUserDetails principal,
                                                      @RequestBody NotificationIdsDTO request) {
        notificationService.restaurar(principal.getUser(), request.ids());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me/recommendations")
    public List<RecommendationResultDTO> recomendacoes(@AuthenticationPrincipal CustomUserDetails principal) {
        return recommendationService.recomendarParaUsuario(principal.getUser());
    }

    // "não tenho interesse": o filme sai das recomendações e pesa contra os parecidos
    @PostMapping("/me/recommendations/{movieId}/dismiss")
    public ResponseEntity<Void> dispensarRecomendacao(@AuthenticationPrincipal CustomUserDetails principal,
                                                      @PathVariable Long movieId) {
        recommendationService.dispensar(principal.getUser(), movieId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/me/recommendations/{movieId}/dismiss")
    public ResponseEntity<Void> desfazerDispensa(@AuthenticationPrincipal CustomUserDetails principal,
                                                 @PathVariable Long movieId) {
        recommendationService.desfazerDispensa(principal.getUser(), movieId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me/movies/{movieId}")
    public MovieUserStateDTO estadoDoFilme(@AuthenticationPrincipal CustomUserDetails principal,
                                           @PathVariable Long movieId) {
        return userService.estadoDoFilme(principal.getUser(), movieId);
    }

    // tudo o que eu fiz com o filme, do mais recente para o mais antigo
    @GetMapping("/me/movies/{movieId}/activity")
    public List<ActivityDTO> atividadeNoFilme(@AuthenticationPrincipal CustomUserDetails principal,
                                              @PathVariable Long movieId) {
        return movieActivityService.atividade(principal.getUser(), movieId);
    }

    // o que as pessoas que eu sigo registraram por último
    // quanto da filmografia de uma pessoa (slug ou id do TMDB) você já viu
    @GetMapping("/me/people/{ref}/progress")
    public PersonProgressDTO progressoNaFilmografia(@AuthenticationPrincipal CustomUserDetails principal,
                                                    @PathVariable String ref) {
        return achievementService.progresso(principal.getUser(), ref);
    }

    // quanto de uma franquia (slug) você já viu
    @GetMapping("/me/franchises/{slug}/progress")
    public FranchiseProgressDTO progressoNaFranquia(@AuthenticationPrincipal CustomUserDetails principal,
                                                   @PathVariable String slug) {
        return achievementService.progressoNaFranquia(principal.getUser(), slug);
    }

    @PutMapping("/me/achievements/{id}")
    public AchievementDTO definirVisibilidadeDaConquista(@AuthenticationPrincipal CustomUserDetails principal,
                                                         @PathVariable Long id,
                                                         @RequestBody AchievementVisibilityDTO body) {
        return achievementService.definirVisibilidade(principal.getUser(), id, body.hidden());
    }

    @PutMapping("/me/achievements/relics")
    public RelicsVisibilityDTO definirVisibilidadeDasReliquias(@AuthenticationPrincipal CustomUserDetails principal,
                                                               @RequestBody RelicsVisibilityDTO body) {
        return new RelicsVisibilityDTO(achievementService.definirVisibilidadeDasReliquias(principal.getUser(), body.hidden()));
    }

    @GetMapping("/me/feed")
    public List<ReviewDTO> feed(@AuthenticationPrincipal CustomUserDetails principal,
                                @RequestParam(defaultValue = "12") int limit,
                                @RequestParam(required = false) Integer perPerson) {
        return socialService.feed(principal.getUser(), limit, perPerson);
    }

    @PutMapping("/me/favorites")
    public List<MovieDTO> definirFavoritos(@AuthenticationPrincipal CustomUserDetails principal,
                                           @RequestBody FavoritesRequestDTO request) {
        return socialService.definirFavoritos(principal.getUser(), request.movieIds());
    }

    // o pôster do filme no meu perfil (reviews, diário e favoritos), mesmo sem registro do filme
    @PutMapping("/me/posters/{movieId}")
    public MoviePosterDTO definirPoster(@AuthenticationPrincipal CustomUserDetails principal,
                                        @PathVariable Long movieId,
                                        @RequestBody MoviePosterRequestDTO request) {
        return moviePosterService.definir(principal.getUser(), movieId, request.posterPath());
    }

    @PutMapping("/me/favorites/actors")
    public List<FavoritePersonDTO> definirAtoresFavoritos(@AuthenticationPrincipal CustomUserDetails principal,
                                                          @RequestBody FavoritePeopleRequestDTO request) {
        return favoritePeopleService.definirFavoritos(principal.getUser(), FavoritePerson.Kind.ACTOR, request.tmdbIds());
    }

    @PutMapping("/me/favorites/directors")
    public List<FavoritePersonDTO> definirDiretoresFavoritos(@AuthenticationPrincipal CustomUserDetails principal,
                                                             @RequestBody FavoritePeopleRequestDTO request) {
        return favoritePeopleService.definirFavoritos(principal.getUser(), FavoritePerson.Kind.DIRECTOR, request.tmdbIds());
    }

    // home: as listas públicas de quem eu sigo
    @GetMapping("/me/friends/lists")
    public List<MovieListDTO> listasDosAmigos(@AuthenticationPrincipal CustomUserDetails principal,
                                              @RequestParam(defaultValue = "6") int limit) {
        return movieListService.listasDosAmigos(principal.getUser(), limit);
    }

    // com movieId, cada lista diz se já tem o filme (o "adicionar à lista" da página do filme)
    @GetMapping("/me/lists")
    public List<MovieListDTO> minhasListas(@AuthenticationPrincipal CustomUserDetails principal,
                                           @RequestParam(required = false) Long movieId) {
        return movieListService.minhasListas(principal.getUser(), movieId);
    }

    // listas de outras pessoas que salvei
    @GetMapping("/me/saved-lists")
    public List<MovieListDTO> listasSalvas(@AuthenticationPrincipal CustomUserDetails principal) {
        return listSocialService.salvas(principal.getUser());
    }

    // página "Amigos": o feed de atividade meu e de quem eu sigo; `before` pede a próxima página
    @GetMapping("/me/friends/feed")
    public ActivityPageDTO feedDosAmigos(@AuthenticationPrincipal CustomUserDetails principal,
                                         @RequestParam(required = false) Instant before,
                                         @RequestParam(defaultValue = "30") int size) {
        return friendsService.feed(principal.getUser(), before, size);
    }

    // quem avaliou os mesmos filmes com notas parecidas
    @GetMapping("/me/similar")
    public List<SimilarUserDTO> gostosParecidos(@AuthenticationPrincipal CustomUserDetails principal) {
        return blockService.filtrar(socialService.gostosParecidos(principal.getUser()), principal.getUser(), SimilarUserDTO::username);
    }

    // perfis que a pessoa bloqueou (configurações)
    @GetMapping("/me/blocks")
    public List<UserSummaryDTO> bloqueados(@AuthenticationPrincipal CustomUserDetails principal) {
        return blockService.bloqueados(principal.getUser());
    }

    // literal: tem prioridade sobre /{username} ("search" é um nome reservado no cadastro)
    @GetMapping("/search")
    public List<UserSummaryDTO> pesquisar(@AuthenticationPrincipal CustomUserDetails principal,
                                          @RequestParam(defaultValue = "") String q) {
        return socialService.pesquisarUsuarios(Normalizer.normalize(q, Normalizer.Form.NFC),
                principal == null ? null : principal.getUser());
    }

    // rota pública; com token, diz também se quem vê segue o perfil
    @GetMapping("/{username}")
    public UserProfileDTO perfil(@AuthenticationPrincipal CustomUserDetails principal,
                                 @PathVariable String username) {
        return userService.perfil(username, principal == null ? null : principal.getUser());
    }

    @PostMapping("/{username}/follow")
    public ResponseEntity<Void> seguir(@AuthenticationPrincipal CustomUserDetails principal,
                                       @PathVariable String username) {
        socialService.seguir(principal.getUser(), username);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{username}/follow")
    public ResponseEntity<Void> deixarDeSeguir(@AuthenticationPrincipal CustomUserDetails principal,
                                               @PathVariable String username) {
        socialService.deixarDeSeguir(principal.getUser(), username);
        return ResponseEntity.noContent().build();
    }

    // bloquear desfaz o seguir dos dois lados e esconde o conteúdo de um para o outro
    @PostMapping("/{username}/block")
    public ResponseEntity<Void> bloquear(@AuthenticationPrincipal CustomUserDetails principal,
                                         @PathVariable String username) {
        blockService.bloquear(principal.getUser(), username);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{username}/block")
    public ResponseEntity<Void> desbloquear(@AuthenticationPrincipal CustomUserDetails principal,
                                            @PathVariable String username) {
        blockService.desbloquear(principal.getUser(), username);
        return ResponseEntity.noContent().build();
    }

    // a URL leva a versão (?v=) e o @, então muda quando a foto ou o @ mudam. Mesmo assim o cache é
    // curto: uma foto removida ou de uma conta excluída não pode continuar circulando por meses
    @GetMapping("/{username}/avatar")
    public ResponseEntity<byte[]> foto(@PathVariable String username) {
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePublic())
                .header("X-Content-Type-Options", "nosniff")
                .body(avatarService.imagem(username));
    }

    @GetMapping("/{username}/followers")
    public List<UserSummaryDTO> seguidores(@PathVariable String username) {
        return socialService.seguidores(username);
    }

    @GetMapping("/{username}/following")
    public List<UserSummaryDTO> seguindo(@PathVariable String username) {
        return socialService.seguindo(username);
    }

    @GetMapping("/{username}/reviews")
    public PageDTO<ReviewDTO> reviews(@PathVariable String username,
                                      @RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "30") int size,
                                      @RequestParam(defaultValue = "false") boolean withText) {
        return userService.reviews(username, page, size, withText);
    }

    // aba Reviews do perfil: filmes e séries juntos; type = filmes, series ou vazio (tudo); year = só esse ano
    @GetMapping("/{username}/diary")
    public PageDTO<DiaryEntryDTO> diario(@PathVariable String username,
                                         @RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "30") int size,
                                         @RequestParam(defaultValue = "false") boolean withText,
                                         @RequestParam(required = false) String type,
                                         @RequestParam(required = false) Integer year) {
        // ano fora do razoável vira o diário inteiro, em vez de um LocalDate inválido
        Integer ano = year != null && year >= 1870 && year <= 9999 ? year : null;
        return userService.diario(username, page, size, withText, UserService.TipoDiario.de(type), ano);
    }

    // todos os filmes assistidos, sem repetir reassistidos; ordem: lancamento (padrão), lancamento-antigos,
    // nota, nota-menor, assistidos, titulo
    @GetMapping("/{username}/films")
    public PageDTO<FilmDTO> filmes(@PathVariable String username,
                                     @RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "48") int size,
                                     @RequestParam(defaultValue = "lancamento") String sort,
                                     @RequestParam(defaultValue = "false") boolean liked) {
        return userService.filmes(username, page, size, sort, liked);
    }

        @GetMapping("/{username}/favorites/people")
    public FavoritePeopleDTO pessoasFavoritas(@PathVariable String username) {
        return favoritePeopleService.favoritos(username);
    }

    // rota pública; para a dona, inclui as conquistas que ela tirou do perfil
    @GetMapping("/{username}/achievements")
    public List<AchievementDTO> conquistas(@AuthenticationPrincipal CustomUserDetails principal,
                                           @PathVariable String username) {
        return achievementService.doUsuario(username, principal == null ? null : principal.getUser());
    }

    @GetMapping("/{username}/watchlist")
    public List<WatchlistItemDTO> watchlist(@PathVariable String username) {
        return userService.watchlist(username);
    }

    // rota pública; no próprio perfil (com token) vêm também as listas privadas
    @GetMapping("/{username}/lists")
    public List<MovieListDTO> listas(@AuthenticationPrincipal CustomUserDetails principal,
                                     @PathVariable String username) {
        return movieListService.listasDoUsuario(username, principal == null ? null : principal.getUser());
    }

    // rota pública: a página da lista (/u/{username}/lista/{slug} no front); privadas só para a dona
    @GetMapping("/{username}/lists/{slug}")
    public MovieListDTO lista(@AuthenticationPrincipal CustomUserDetails principal,
                              @PathVariable String username,
                              @PathVariable String slug) {
        return movieListService.buscarPorSlug(username, slug, principal == null ? null : principal.getUser());
    }

    // a retrospectiva é exclusiva de quem é dono do diário: só existe em /users/me
    @GetMapping("/me/retrospective")
    public RetrospectiveDTO retrospectiva(@AuthenticationPrincipal CustomUserDetails principal,
                                          @RequestParam String month) {
        return retrospectiveService.retrospectiva(principal.getUser(), month);
    }

    @GetMapping("/me/retrospective/year")
    public AnnualRetrospectiveDTO retrospectivaAnual(@AuthenticationPrincipal CustomUserDetails principal,
                                                     @RequestParam int year) {
        return retrospectiveService.retrospectivaAnual(principal.getUser(), year);
    }

    @GetMapping("/me/retrospective/months")
    public List<String> mesesComRetrospectiva(@AuthenticationPrincipal CustomUserDetails principal) {
        return retrospectiveService.mesesDisponiveis(principal.getUser());
    }
}

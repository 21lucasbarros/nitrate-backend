package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import com.lucasbarros.nitrate.dto.ReviewDTO;
import com.lucasbarros.nitrate.dto.ReviewRequestDTO;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.Review;
import com.lucasbarros.nitrate.entities.ReviewCollaboration;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.WatchlistRepository;
import com.lucasbarros.nitrate.services.exceptions.ForbiddenException;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

@Service
public class ReviewService {

    private static final int TEXTO_MAX = 20000;

    @Autowired private ReviewRepository reviewRepository;
    @Autowired private MovieRepository movieRepository;
    @Autowired private WatchlistRepository watchlistRepository;
    @Autowired private GraphExpansionService graphExpansionService;
    @Autowired private ReviewSocialService reviewSocialService;
    @Autowired private RecommendationService recommendationService;
    @Autowired private AchievementService achievementService;
    @Autowired private ReviewCollaborationService collaborationService;
    @Autowired private PosterService posterService;
    @Autowired private MoviePosterService moviePosterService;

    @Transactional
    public ReviewDTO criar(User user, ReviewRequestDTO request) {
        NitrateAccountService.somenteListas(user, "A conta do Nitrate não registra filmes nem séries.");
        if (request.getMovieId() == null) {
            throw new ValidacaoException("Informe o filme (movieId)");
        }
        Movie filme = movieRepository.findById(request.getMovieId())
                .orElseThrow(() -> new ResourceNotFoundException("Filme não encontrado. Id: " + request.getMovieId()));

        Review review = registrar(user, filme, request);
        collaborationService.definirConvites(user, review, request.getWatchedWith());
        return new ReviewDTO(review);
    }

    /**
     * Aceita o convite de review em conjunto: com `request`, quem foi convidado escreve a própria
     * review; sem, a review de quem convidou é copiada para ele (nota, curtida, texto e data).
     */
    @Transactional
    public ReviewDTO aceitarColaboracao(User user, Long collaborationId, ReviewRequestDTO request) {
        NitrateAccountService.somenteListas(user, "A conta do Nitrate não registra filmes nem séries.");
        ReviewCollaboration c = collaborationService.paraResponder(user, collaborationId);
        Review original = c.getAuthorReview();
        boolean compartilhada = request == null;
        ReviewRequestDTO dados = compartilhada ? copiaDe(original) : request;
        dados.setWatchedWith(null); // a sessão já está definida pelo convite

        Review review = registrar(user, original.getMovie(), dados);
        collaborationService.concluirAceite(c, review, compartilhada);
        return new ReviewDTO(review);
    }

    private static ReviewRequestDTO copiaDe(Review original) {
        ReviewRequestDTO dados = new ReviewRequestDTO();
        dados.setRating(original.getRating());
        dados.setText(original.getText());
        dados.setLiked(original.isLiked());
        dados.setSpoiler(original.isSpoiler());
        dados.setWatchedOn(original.getWatchedOn());
        return dados;
    }

    // o registro em si: salva, tira da watchlist e atualiza grafo, recomendações e conquistas
    private Review registrar(User user, Movie filme, ReviewRequestDTO request) {
        boolean jaAssistiu = reviewRepository.existsByUserAndMovie(user, filme);

        Review review = new Review(user, filme);
        aplicar(review, request);
        if (jaAssistiu) review.setRewatch(true); // segunda review do mesmo filme é sempre reassistido
        review = reviewRepository.save(review);
        definirPoster(review, request.getPosterPath());

        // assistiu, então sai da watchlist
        watchlistRepository.findByUserAndMovie(user, filme).ifPresent(watchlistRepository::delete);

        expandirGrafoSeGostou(review);
        recommendationService.invalidar(user.getId());
        conferirConquistasDepoisDoCommit(user.getId(), filme.getId());
        return review;
    }

    // a conferência roda em outra thread: antes do commit ela ainda não veria a review nova
    private void conferirConquistasDepoisDoCommit(Long userId, Long movieId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                achievementService.conferirDepoisDoRegistro(userId, movieId);
            }
        });
    }

    /**
     * Usado na importação: cria a review só se ainda não existir (nunca sobrescreve) e com a
     * data original do registro. Não dispara a expansão do grafo: num import de centenas de
     * filmes isso importaria milhares de filmes de uma vez; o cron diário cuida disso.
     */
    @Transactional
    public boolean criarSeNaoExistir(User user, Long movieId, ReviewRequestDTO request, LocalDate registradoEm) {
        Movie filme = movieRepository.findById(movieId)
                .orElseThrow(() -> new ResourceNotFoundException("Filme não encontrado. Id: " + movieId));
        if (reviewRepository.existsByUserAndMovie(user, filme)) {
            return false;
        }

        Review review = new Review(user, filme);
        // nota de antes da estreia (sessão de festival no Letterboxd, por exemplo) entra sem a nota
        if (!filme.notaLiberada()) request.setRating(null);
        aplicar(review, request);
        if (registradoEm != null) {
            Instant data = registradoEm.atStartOfDay(ZoneOffset.UTC).toInstant();
            review.setCreatedAt(data);
            review.setUpdatedAt(data);
        }
        reviewRepository.save(review);
        watchlistRepository.findByUserAndMovie(user, filme).ifPresent(watchlistRepository::delete);
        recommendationService.invalidar(user.getId());
        return true;
    }

    @Transactional
    public ReviewDTO atualizar(User user, Long id, ReviewRequestDTO request) {
        Review review = buscarDoUsuario(user, id);
        aplicar(review, request);
        definirPoster(review, request.getPosterPath());
        review.setUpdatedAt(Instant.now());
        collaborationService.definirConvites(user, review, request.getWatchedWith());
        collaborationService.aoAtualizar(review);
        expandirGrafoSeGostou(review);
        recommendationService.invalidar(user.getId());
        return new ReviewDTO(review);
    }

    @Transactional
    public void deletar(User user, Long id) {
        Review review = buscarDoUsuario(user, id);
        reviewSocialService.limparReview(review);
        collaborationService.aoApagar(review);
        reviewRepository.delete(review);
        recommendationService.invalidar(user.getId());
    }

    @Transactional(readOnly = true)
    public List<ReviewDTO> recentes(int limite) {
        int tamanho = Math.min(Math.max(1, limite), 20);
        return paraDTO(reviewRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(0, tamanho)));
    }

    @Transactional(readOnly = true)
    public ReviewDTO buscarPorId(Long id) {
        return reviewRepository.findById(id)
                .map(ReviewDTO::new)
                .orElseThrow(() -> new ResourceNotFoundException("Review não encontrada. Id: " + id));
    }

    @Transactional(readOnly = true)
    public List<ReviewDTO> destaques() {
        return paraDTO(reviewRepository.findTop3ByTextIsNotNullAndSpoilerFalseOrderByCreatedAtDesc());
    }

    // a página do filme mostra as mais recentes; mais que isso só pesaria na resposta
    private static final int REVIEWS_DO_FILME_MAX = 200;

    @Transactional(readOnly = true)
    public List<ReviewDTO> doFilme(Long movieId) {
        Movie filme = movieRepository.findById(movieId)
                .orElseThrow(() -> new ResourceNotFoundException("Filme não encontrado. Id: " + movieId));
        return paraDTO(reviewRepository.findByMovieOrderByCreatedAtDesc(filme, PageRequest.of(0, REVIEWS_DO_FILME_MAX)));
    }

    // gostou do filme: o diretor e o elenco dele passam a alimentar o grafo (em segundo plano)
    private void expandirGrafoSeGostou(Review review) {
        boolean gostou = review.isLiked()
                || (review.getRating() != null && review.getRating() >= GraphExpansionService.NOTA_MINIMA_SEMENTE);
        if (gostou && !review.getMovie().isGrafoExpandido()) {
            graphExpansionService.expandir(review.getMovie().getId());
        }
    }

    private Review buscarDoUsuario(User user, Long id) {
        Review review = reviewRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Review não encontrada. Id: " + id));
        if (!review.getUser().getId().equals(user.getId())) {
            throw new ForbiddenException("Você só pode alterar as suas próprias reviews.");
        }
        return review;
    }

    private void aplicar(Review review, ReviewRequestDTO request) {
        Double nota = request.getRating();
        if (nota != null && (nota < 0.5 || nota > 5 || nota * 2 != Math.floor(nota * 2))) {
            throw new ValidacaoException("A nota deve ir de 0.5 a 5, em passos de 0.5");
        }
        // antes da estreia dá para registrar, escrever e curtir; a nota libera 2 semanas antes (pré-estreias)
        if (nota != null && !review.getMovie().notaLiberada()) {
            throw new ValidacaoException("Este filme ainda não estreou: a nota fica liberada " + Movie.DIAS_PRE_ESTREIA
                    + " dias antes da estreia");
        }

        String texto = request.getText() == null ? null : request.getText().trim();
        if (texto != null && texto.isEmpty()) texto = null;
        if (texto != null && texto.length() > TEXTO_MAX) {
            throw new ValidacaoException("A review pode ter no máximo " + TEXTO_MAX + " caracteres");
        }

        LocalDate assistidoEm = request.getWatchedOn() == null ? LocalDate.now() : request.getWatchedOn();
        if (assistidoEm.isAfter(LocalDate.now())) {
            throw new ValidacaoException("A data em que assistiu não pode estar no futuro");
        }

        review.setRating(nota);
        review.setText(texto);
        review.setLiked(request.isLiked());
        review.setRewatch(request.isRewatch());
        // sem texto não há o que esconder
        review.setSpoiler(texto != null && request.isSpoiler());
        review.setWatchedOn(assistidoEm);
    }

    /**
     * O pôster vale para o filme no perfil, e não para um registro só: muda em todos os registros
     * da pessoa daquele filme (e na escolha guardada pelo MoviePosterService). Sem `caminho` (nulo),
     * não muda, e um registro novo segue a escolha já feita (nos registros anteriores ou nos favoritos).
     */
    private void definirPoster(Review review, String caminho) {
        List<Review> registros = reviewRepository.findByUserAndMovieOrderByCreatedAtDesc(review.getUser(), review.getMovie());
        String poster;
        if (caminho == null) {
            if (review.getPosterPath() != null) return;
            poster = registros.stream().map(Review::getPosterPath).filter(p -> p != null).findFirst()
                    .orElseGet(() -> moviePosterService.escolhido(review.getUser(), review.getMovie()));
        } else {
            poster = posterService.conferirFilme(review.getMovie(), caminho);
            moviePosterService.guardar(review.getUser(), review.getMovie(), poster);
        }
        review.setPosterPath(poster);
        registros.forEach(r -> r.setPosterPath(poster));
    }

    private List<ReviewDTO> paraDTO(List<Review> reviews) {
        List<ReviewDTO> dtos = new ArrayList<>();
        for (Review review : reviews) {
            dtos.add(new ReviewDTO(review));
        }
        return dtos;
    }
}

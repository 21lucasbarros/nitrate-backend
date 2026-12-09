package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.AdminReportDTO;
import com.lucasbarros.nitrate.dto.ReportRequestDTO;
import com.lucasbarros.nitrate.entities.ListComment;
import com.lucasbarros.nitrate.entities.MovieList;
import com.lucasbarros.nitrate.entities.Report;
import com.lucasbarros.nitrate.entities.Review;
import com.lucasbarros.nitrate.entities.ReviewComment;
import com.lucasbarros.nitrate.entities.SeriesReview;
import com.lucasbarros.nitrate.entities.SeriesReviewComment;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.repositories.ListCommentRepository;
import com.lucasbarros.nitrate.repositories.MovieListRepository;
import com.lucasbarros.nitrate.repositories.ReportRepository;
import com.lucasbarros.nitrate.repositories.ReviewCommentRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.SeriesReviewCommentRepository;
import com.lucasbarros.nitrate.repositories.SeriesReviewRepository;
import com.lucasbarros.nitrate.repositories.UserRepository;
import com.lucasbarros.nitrate.security.RateLimiter;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import com.lucasbarros.nitrate.services.exceptions.TooManyRequestsException;
import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * Denúncias de perfis, reviews, registros de série, listas e comentários, e a fila delas no painel
 * de admin: dispensar ou apagar o conteúdo denunciado (no perfil, limpar a bio, as redes, a foto e o
 * fundo). As denúncias abertas do mesmo conteúdo são resolvidas juntas.
 */
@Service
public class ReportService {

    public static final int DETALHES_MAX = 500;
    private static final int COPIA_MAX = 2000;
    private static final int FILA_MAX = 200;
    // denúncias em massa só encheriam a fila do admin
    private static final int DENUNCIAS_MAX = 20;
    private static final Duration JANELA_DENUNCIAS = Duration.ofHours(1);

    @Autowired private ReportRepository reportRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ReviewRepository reviewRepository;
    @Autowired private SeriesReviewRepository seriesReviewRepository;
    @Autowired private ReviewCommentRepository reviewCommentRepository;
    @Autowired private SeriesReviewCommentRepository seriesReviewCommentRepository;
    @Autowired private ListCommentRepository listCommentRepository;
    @Autowired private MovieListRepository movieListRepository;
    @Autowired private MovieListService movieListService;
    @Autowired private ReviewService reviewService;
    @Autowired private SeriesDiaryService seriesDiaryService;
    @Autowired private ReviewSocialService reviewSocialService;
    @Autowired private SeriesReviewSocialService seriesReviewSocialService;
    @Autowired private ListSocialService listSocialService;
    @Autowired private AvatarService avatarService;
    @Autowired private ProfileCoverService profileCoverService;
    @Autowired private RateLimiter rateLimiter;

    // o que foi denunciado: o dono, a cópia do texto e o endereço no site
    private record Alvo(User dono, Long id, String copia, String caminho) {}

    /** denunciar de novo o que a pessoa já denunciou (e ainda espera o admin) não duplica */
    @Transactional
    public void denunciar(User eu, ReportRequestDTO request) {
        if (request == null) throw new ValidacaoException("Diga o que você quer denunciar.");
        Report.TargetType tipo = enumOuErro(Report.TargetType.class, request.type(), "Tipo de denúncia inválido.");
        Report.Reason motivo = enumOuErro(Report.Reason.class, request.reason(), "Escolha o motivo da denúncia.");
        String detalhes = request.details() == null ? null : request.details().trim();
        if (detalhes != null && detalhes.isEmpty()) detalhes = null;
        if (detalhes != null && detalhes.length() > DETALHES_MAX) {
            throw new ValidacaoException("Os detalhes podem ter até " + DETALHES_MAX + " caracteres.");
        }
        if (motivo == Report.Reason.OTHER && detalhes == null) {
            throw new ValidacaoException("Conte em poucas palavras o que aconteceu.");
        }

        Alvo alvo = alvo(eu, tipo, request);
        if (alvo.dono().getId().equals(eu.getId())) {
            throw new ValidacaoException("Você não pode denunciar algo seu.");
        }
        if (reportRepository.existeAberta(eu, tipo, alvo.id())) return;
        if (!rateLimiter.tentar("denunciar:" + eu.getId(), DENUNCIAS_MAX, JANELA_DENUNCIAS)) {
            throw new TooManyRequestsException("Você fez muitas denúncias em pouco tempo. Espere um pouco e tente de novo.");
        }
        reportRepository.save(new Report(userRepository.getReferenceById(eu.getId()), alvo.dono(), tipo, alvo.id(),
                motivo, detalhes, cortar(alvo.copia()), alvo.caminho()));
    }

    /** a fila do painel, da mais recente para a mais antiga; `todas` = também as já resolvidas */
    @Transactional(readOnly = true)
    public List<AdminReportDTO> fila(boolean todas) {
        PageRequest pagina = PageRequest.of(0, FILA_MAX);
        List<Report> denuncias = todas
                ? reportRepository.findAllByOrderByCreatedAtDescIdDesc(pagina)
                : reportRepository.findByStatusOrderByCreatedAtDescIdDesc(Report.Status.OPEN, pagina);
        return denuncias.stream().map(AdminReportDTO::new).toList();
    }

    @Transactional(readOnly = true)
    public long abertas() {
        return reportRepository.countByStatus(Report.Status.OPEN);
    }

    /** nada a fazer: a denúncia (e as outras abertas do mesmo conteúdo) saem da fila */
    @Transactional
    public void dispensar(Long id) {
        resolverTodas(buscar(id), Report.Status.DISMISSED);
    }

    /** apaga o conteúdo denunciado; se ele já não existe, só resolve as denúncias */
    @Transactional
    public void remover(Long id) {
        Report denuncia = buscar(id);
        Long alvo = denuncia.getTargetId();
        switch (denuncia.getTargetType()) {
            case USER -> userRepository.findById(alvo).ifPresent(this::limparPerfil);
            case REVIEW -> reviewRepository.findById(alvo)
                    .ifPresent(r -> reviewService.deletar(r.getUser(), r.getId()));
            case SERIES_REVIEW -> seriesReviewRepository.findById(alvo)
                    .ifPresent(r -> seriesDiaryService.deletar(r.getUser(), r.getId()));
            case REVIEW_COMMENT -> reviewCommentRepository.findById(alvo)
                    .ifPresent(c -> reviewSocialService.excluirComentario(c.getUser(), c.getReview().getId(), c.getId()));
            case SERIES_REVIEW_COMMENT -> seriesReviewCommentRepository.findById(alvo)
                    .ifPresent(c -> seriesReviewSocialService.excluirComentario(c.getUser(), c.getReview().getId(), c.getId()));
            case LIST -> movieListRepository.findById(alvo)
                    .ifPresent(l -> movieListService.excluir(l.getUser(), l.getId()));
            case LIST_COMMENT -> listCommentRepository.findById(alvo)
                    .ifPresent(c -> listSocialService.excluirComentario(c.getUser(), c.getList().getId(), c.getId()));
        }
        resolverTodas(denuncia, Report.Status.REMOVED);
    }

    // o perfil fica só com o nome igual ao @: sem bio, redes, foto e fundo
    private void limparPerfil(User user) {
        user.setName(user.getUsername());
        user.setBio(null);
        user.setTwitter(null);
        user.setInstagram(null);
        userRepository.save(user);
        avatarService.remover(user);
        profileCoverService.remover(user);
    }

    private void resolverTodas(Report denuncia, Report.Status status) {
        denuncia.resolver(status);
        for (Report outra : reportRepository.findAbertasDoMesmoAlvo(denuncia.getTargetType(), denuncia.getTargetId())) {
            outra.resolver(status);
        }
    }

    private Alvo alvo(User eu, Report.TargetType tipo, ReportRequestDTO request) {
        if (tipo == Report.TargetType.USER) {
            String username = request.username() == null ? "" : request.username().trim();
            User user = userRepository.findFirstByUsernameIgnoreCase(username)
                    .orElseThrow(() -> new ResourceNotFoundException("Usuário não encontrado: " + username));
            String copia = user.getName() + " (@" + user.getUsername() + ")"
                    + (user.getBio() == null ? "" : "\n" + user.getBio())
                    + (user.getTwitter() == null ? "" : "\nX: " + user.getTwitter())
                    + (user.getInstagram() == null ? "" : "\nInstagram: " + user.getInstagram());
            return new Alvo(user, user.getId(), copia, "/u/" + user.getUsername());
        }
        Long id = request.targetId();
        if (id == null) throw new ValidacaoException("Diga o que você quer denunciar.");
        return switch (tipo) {
            case REVIEW -> {
                Review r = reviewRepository.findById(id).orElseThrow(() -> naoEncontrado("Review", id));
                yield new Alvo(r.getUser(), r.getId(), "Review de " + r.getMovie().getTitle() + ": " + textoOuVazio(r.getText()),
                        "/u/" + r.getUser().getUsername() + "/reviews/" + r.getId());
            }
            case SERIES_REVIEW -> {
                SeriesReview r = seriesReviewRepository.findById(id).orElseThrow(() -> naoEncontrado("Registro", id));
                yield new Alvo(r.getUser(), r.getId(), "Registro de " + r.getSeries().getName() + ": " + textoOuVazio(r.getText()),
                        "/u/" + r.getUser().getUsername() + "/series/" + r.getId());
            }
            case REVIEW_COMMENT -> {
                ReviewComment c = reviewCommentRepository.findById(id).orElseThrow(() -> naoEncontrado("Comentário", id));
                Review r = c.getReview();
                yield new Alvo(c.getUser(), c.getId(), c.getText(),
                        "/u/" + r.getUser().getUsername() + "/reviews/" + r.getId() + "#comentarios");
            }
            case SERIES_REVIEW_COMMENT -> {
                SeriesReviewComment c = seriesReviewCommentRepository.findById(id).orElseThrow(() -> naoEncontrado("Comentário", id));
                SeriesReview r = c.getReview();
                yield new Alvo(c.getUser(), c.getId(), c.getText(),
                        "/u/" + r.getUser().getUsername() + "/series/" + r.getId() + "#comentarios");
            }
            case LIST -> {
                // privada de outra pessoa: responde como se não existisse
                MovieList l = movieListService.buscarVisivel(id, eu);
                yield new Alvo(l.getUser(), l.getId(), l.getName() + (l.getDescription() == null ? "" : "\n" + l.getDescription()),
                        "/lista/" + l.getId());
            }
            case LIST_COMMENT -> {
                ListComment c = listCommentRepository.findById(id).orElseThrow(() -> naoEncontrado("Comentário", id));
                yield new Alvo(c.getUser(), c.getId(), c.getText(), "/lista/" + c.getList().getId() + "#comentarios");
            }
            case USER -> throw new IllegalStateException();
        };
    }

    private Report buscar(Long id) {
        return reportRepository.findById(id).orElseThrow(() -> naoEncontrado("Denúncia", id));
    }

    private static ResourceNotFoundException naoEncontrado(String oQue, Long id) {
        return new ResourceNotFoundException(oQue + " não encontrado(a). Id: " + id);
    }

    private static String textoOuVazio(String texto) {
        return texto == null || texto.isBlank() ? "(sem texto)" : texto;
    }

    private static String cortar(String texto) {
        if (texto == null) return null;
        return texto.length() <= COPIA_MAX ? texto : texto.substring(0, COPIA_MAX - 1) + "…";
    }

    private static <E extends Enum<E>> E enumOuErro(Class<E> tipo, String valor, String mensagem) {
        if (valor == null) throw new ValidacaoException(mensagem);
        try {
            return Enum.valueOf(tipo, valor.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ValidacaoException(mensagem);
        }
    }
}

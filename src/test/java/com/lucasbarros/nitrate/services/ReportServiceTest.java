package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.ReportRequestDTO;
import com.lucasbarros.nitrate.entities.Report;
import com.lucasbarros.nitrate.entities.Review;
import com.lucasbarros.nitrate.entities.ReviewComment;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.repositories.ReportRepository;
import com.lucasbarros.nitrate.repositories.ReviewCommentRepository;
import com.lucasbarros.nitrate.repositories.UserRepository;
import com.lucasbarros.nitrate.security.RateLimiter;
import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// denunciar e a fila do admin (sem banco)
@ExtendWith(MockitoExtension.class)
class ReportServiceTest {

    @Mock private ReportRepository reportRepository;
    @Mock private UserRepository userRepository;
    @Mock private ReviewCommentRepository reviewCommentRepository;
    @Mock private ReviewSocialService reviewSocialService;
    @Mock private AvatarService avatarService;
    @Mock private ProfileCoverService profileCoverService;
    @Spy private RateLimiter rateLimiter = new RateLimiter();
    @InjectMocks private ReportService reportService;

    private User ana;
    private User bia;

    @BeforeEach
    void configura() {
        ana = usuario(1L, "ana");
        bia = usuario(2L, "bia");
        bia.setBio("bio ofensiva");
        lenient().when(userRepository.getReferenceById(1L)).thenReturn(ana);
        lenient().when(userRepository.findFirstByUsernameIgnoreCase("bia")).thenReturn(Optional.of(bia));
        lenient().when(userRepository.findFirstByUsernameIgnoreCase("ana")).thenReturn(Optional.of(ana));
    }

    private static User usuario(Long id, String username) {
        User u = new User(username, username, username + "@x.com", "hash");
        u.setId(id);
        return u;
    }

    @Test
    void denunciaDePerfilGuardaACopiaEOEndereco() {
        reportService.denunciar(ana, new ReportRequestDTO("user", null, "bia", "harassment", "  "));

        ArgumentCaptor<Report> salva = ArgumentCaptor.forClass(Report.class);
        verify(reportRepository).save(salva.capture());
        Report r = salva.getValue();
        assertEquals(Report.TargetType.USER, r.getTargetType());
        assertEquals(2L, r.getTargetId());
        assertEquals(Report.Reason.HARASSMENT, r.getReason());
        assertEquals("/u/bia", r.getPath());
        assertEquals(null, r.getDetails());
        assertEquals("bia (@bia)\nbio ofensiva", r.getSnapshot());
    }

    @Test
    void naoDenunciaASiMesmo() {
        assertThrows(ValidacaoException.class,
                () -> reportService.denunciar(ana, new ReportRequestDTO("USER", null, "ana", "SPAM", null)));
        verify(reportRepository, never()).save(any());
    }

    @Test
    void motivoOutroPedeDetalhes() {
        assertThrows(ValidacaoException.class,
                () -> reportService.denunciar(ana, new ReportRequestDTO("USER", null, "bia", "OTHER", null)));
    }

    @Test
    void tipoOuMotivoInvalido() {
        assertThrows(ValidacaoException.class,
                () -> reportService.denunciar(ana, new ReportRequestDTO("FOTO", 1L, null, "SPAM", null)));
        assertThrows(ValidacaoException.class,
                () -> reportService.denunciar(ana, new ReportRequestDTO("USER", null, "bia", "CHATO", null)));
    }

    @Test
    void denunciarDeNovoNaoDuplica() {
        when(reportRepository.existeAberta(ana, Report.TargetType.USER, 2L)).thenReturn(true);
        reportService.denunciar(ana, new ReportRequestDTO("USER", null, "bia", "SPAM", null));
        verify(reportRepository, never()).save(any());
    }

    @Test
    void removerComentarioApagaPeloAutorEResolveAsDenunciasDoMesmoComentario() {
        ReviewComment comentario = mock(ReviewComment.class);
        Review review = mock(Review.class);
        when(comentario.getUser()).thenReturn(bia);
        when(comentario.getId()).thenReturn(30L);
        when(comentario.getReview()).thenReturn(review);
        when(review.getId()).thenReturn(10L);
        when(reviewCommentRepository.findById(30L)).thenReturn(Optional.of(comentario));

        Report denuncia = new Report(ana, bia, Report.TargetType.REVIEW_COMMENT, 30L, Report.Reason.HATE, null, "x", "/u/c/reviews/10");
        Report outra = new Report(usuario(3L, "caio"), bia, Report.TargetType.REVIEW_COMMENT, 30L, Report.Reason.SPAM, null, "x", "/u/c/reviews/10");
        when(reportRepository.findById(7L)).thenReturn(Optional.of(denuncia));
        when(reportRepository.findAbertasDoMesmoAlvo(Report.TargetType.REVIEW_COMMENT, 30L)).thenReturn(List.of(denuncia, outra));

        reportService.remover(7L);

        verify(reviewSocialService).excluirComentario(bia, 10L, 30L);
        assertEquals(Report.Status.REMOVED, denuncia.getStatus());
        assertEquals(Report.Status.REMOVED, outra.getStatus());
        assertNotNull(outra.getResolvedAt());
    }

    @Test
    void removerPerfilLimpaBioRedesFotoEFundo() {
        bia.setTwitter("bia");
        Report denuncia = new Report(ana, bia, Report.TargetType.USER, 2L, Report.Reason.HATE, null, "x", "/u/bia");
        when(reportRepository.findById(8L)).thenReturn(Optional.of(denuncia));
        when(userRepository.findById(2L)).thenReturn(Optional.of(bia));

        reportService.remover(8L);

        assertEquals(null, bia.getBio());
        assertEquals(null, bia.getTwitter());
        assertEquals("bia", bia.getName());
        verify(avatarService).remover(bia);
        verify(profileCoverService).remover(bia);
        assertEquals(Report.Status.REMOVED, denuncia.getStatus());
    }

    @Test
    void dispensarResolveSemApagar() {
        Report denuncia = new Report(ana, bia, Report.TargetType.USER, 2L, Report.Reason.SPAM, null, "x", "/u/bia");
        when(reportRepository.findById(9L)).thenReturn(Optional.of(denuncia));

        reportService.dispensar(9L);

        assertEquals(Report.Status.DISMISSED, denuncia.getStatus());
        verify(avatarService, never()).remover(any());
    }
}

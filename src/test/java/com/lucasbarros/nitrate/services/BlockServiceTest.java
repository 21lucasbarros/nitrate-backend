package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.UserSummaryDTO;
import com.lucasbarros.nitrate.entities.Follow;
import com.lucasbarros.nitrate.entities.Notification;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserBlock;
import com.lucasbarros.nitrate.repositories.FollowRepository;
import com.lucasbarros.nitrate.repositories.NotificationRepository;
import com.lucasbarros.nitrate.repositories.UserBlockRepository;
import com.lucasbarros.nitrate.repositories.UserRepository;
import com.lucasbarros.nitrate.services.exceptions.ForbiddenException;
import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// bloquear: desfaz o seguir dos dois lados, impede interações e esconde o conteúdo (sem banco)
@ExtendWith(MockitoExtension.class)
class BlockServiceTest {

    @Mock private UserBlockRepository userBlockRepository;
    @Mock private UserRepository userRepository;
    @Mock private FollowRepository followRepository;
    @Mock private NotificationRepository notificationRepository;
    @InjectMocks private BlockService blockService;

    private User ana;
    private User bia;

    @BeforeEach
    void configura() {
        ana = usuario(1L, "ana");
        bia = usuario(2L, "Bia");
        lenient().when(userRepository.findFirstByUsernameIgnoreCase("Bia")).thenReturn(Optional.of(bia));
        lenient().when(userRepository.findFirstByUsernameIgnoreCase("ana")).thenReturn(Optional.of(ana));
        lenient().when(userRepository.getReferenceById(1L)).thenReturn(ana);
    }

    private static User usuario(Long id, String username) {
        User u = new User(username, username, username + "@x.com", "hash");
        u.setId(id);
        return u;
    }

    @Test
    void bloquearDesfazOSeguirDosDoisLadosEApagaOsAvisos() {
        Follow anaSegueBia = new Follow(ana, bia);
        Follow biaSegueAna = new Follow(bia, ana);
        when(followRepository.findByFollowerAndFollowed(ana, bia)).thenReturn(Optional.of(anaSegueBia));
        when(followRepository.findByFollowerAndFollowed(bia, ana)).thenReturn(Optional.of(biaSegueAna));

        blockService.bloquear(ana, "Bia");

        verify(userBlockRepository).save(any(UserBlock.class));
        // Follow sem id: o equals não distingue os dois, então confere as instâncias
        ArgumentCaptor<Follow> apagados = ArgumentCaptor.forClass(Follow.class);
        verify(followRepository, times(2)).delete(apagados.capture());
        assertSame(anaSegueBia, apagados.getAllValues().get(0));
        assertSame(biaSegueAna, apagados.getAllValues().get(1));
        verify(notificationRepository).deleteByUserAndActorAndType(bia, ana, Notification.Type.FOLLOW);
        verify(notificationRepository).deleteByUserAndActorAndType(ana, bia, Notification.Type.FOLLOW);
    }

    @Test
    void bloquearDeNovoNaoDuplica() {
        when(userBlockRepository.existsByBlockerAndBlocked(ana, bia)).thenReturn(true);
        blockService.bloquear(ana, "Bia");
        verify(userBlockRepository, never()).save(any());
    }

    @Test
    void naoBloqueiaASiMesmo() {
        assertThrows(ValidacaoException.class, () -> blockService.bloquear(ana, "ana"));
        verify(userBlockRepository, never()).save(any());
    }

    @Test
    void interacaoRecusadaQuandoQualquerUmBloqueou() {
        when(userBlockRepository.existsEntre(bia, ana)).thenReturn(true);
        assertThrows(ForbiddenException.class, () -> blockService.exigirSemBloqueio(bia, ana, "não"));
    }

    @Test
    void semBloqueioComASiMesmoNemComVisitante() {
        assertFalse(blockService.entre(ana, ana));
        assertFalse(blockService.entre(null, ana));
    }

    @Test
    void filtraOConteudoDeQuemBloqueouEDeQuemFoiBloqueado() {
        User caio = usuario(3L, "caio");
        when(userBlockRepository.usernamesBloqueadosPor(ana)).thenReturn(List.of("bia"));
        when(userBlockRepository.usernamesQueBloquearam(ana)).thenReturn(List.of("caio"));
        List<UserSummaryDTO> autores = List.of(new UserSummaryDTO(bia), new UserSummaryDTO(caio), new UserSummaryDTO(ana));

        List<UserSummaryDTO> visiveis = blockService.filtrar(autores, ana, UserSummaryDTO::getUsername);

        assertEquals(List.of("ana"), visiveis.stream().map(UserSummaryDTO::getUsername).toList());
    }

    @Test
    void visitanteVeTudo() {
        List<UserSummaryDTO> autores = List.of(new UserSummaryDTO(bia));
        assertSame(autores, blockService.filtrar(autores, null, UserSummaryDTO::getUsername));
        verify(userBlockRepository, never()).usernamesBloqueadosPor(any());
    }
}

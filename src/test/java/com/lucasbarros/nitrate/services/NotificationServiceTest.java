package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.repositories.NotificationRepository;
import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

// dispensar e restaurar notificações do sino (sem banco)
@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    @Mock private NotificationRepository notificationRepository;
    @Mock private AchievementService achievementService;
    @InjectMocks private NotificationService notificationService;

    private final User ana = new User("ana", "ana", "ana@x.com", "hash");

    @Test
    void dispensarIgnoraRepetidosENulos() {
        notificationService.dispensar(ana, Arrays.asList(3L, 3L, null, 7L));
        verify(notificationRepository).dispensar(eq(ana), eq(Set.of(3L, 7L)), any());
    }

    @Test
    void dispensarSemIdsFalha() {
        assertThrows(ValidacaoException.class, () -> notificationService.dispensar(ana, List.of()));
        assertThrows(ValidacaoException.class, () -> notificationService.dispensar(ana, null));
        assertThrows(ValidacaoException.class, () -> notificationService.restaurar(ana, Arrays.asList((Long) null)));
        verify(notificationRepository, never()).dispensar(any(), anyCollection(), any());
        verify(notificationRepository, never()).restaurar(any(), anyCollection());
    }

    @Test
    void dispensarTemLimitePorVez() {
        List<Long> muitos = LongStream.rangeClosed(1, 101).boxed().toList();
        assertThrows(ValidacaoException.class, () -> notificationService.dispensar(ana, muitos));
    }

    @Test
    void restaurarDevolveSoAsPedidas() {
        notificationService.restaurar(ana, List.of(5L));
        verify(notificationRepository).restaurar(ana, Set.of(5L));
    }
}

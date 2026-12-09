package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.entities.Notification;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserAchievement;
import com.lucasbarros.nitrate.repositories.NotificationRepository;
import com.lucasbarros.nitrate.repositories.RevokedAchievementRepository;
import com.lucasbarros.nitrate.repositories.UserAchievementRepository;
import com.lucasbarros.nitrate.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// aviso de conquista: o sino avisa só quando a conquista entra de fato, não quando ela já existia (sem banco)
@ExtendWith(MockitoExtension.class)
class AchievementServiceTest {

    @Mock private UserAchievementRepository achievementRepository;
    @Mock private UserRepository userRepository;
    @Mock private NotificationRepository notificationRepository;
    @Mock private RevokedAchievementRepository revokedRepository;
    @InjectMocks private AchievementService service;

    private User ana;
    private User bia;

    @BeforeEach
    void setUp() {
        ana = new User("Ana", "ana", "ana@x.com", "hash");
        ana.setId(1L);
        bia = new User("Bia", "bia", "bia@x.com", "hash");
        bia.setId(2L);
        when(userRepository.findFirstByUsernameIgnoreCase("ana")).thenReturn(Optional.of(ana));
        when(userRepository.findFirstByUsernameIgnoreCase("bia")).thenReturn(Optional.of(bia));
    }

    @Test
    void conquistaNovaAvisaQuemGanhou() {
        when(achievementRepository.findByUserAndTypeAndPersonTmdbId(ana, UserAchievement.MAIOR_FAN_USUARIO, 2L))
                .thenReturn(Optional.empty());
        when(achievementRepository.save(any(UserAchievement.class))).thenAnswer(i -> i.getArgument(0));

        service.concederManual("ana", "MAIOR_FAN_USUARIO", "@bia");

        ArgumentCaptor<Notification> aviso = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).save(aviso.capture());
        assertEquals(Notification.Type.ACHIEVEMENT, aviso.getValue().getType());
        assertSame(ana, aviso.getValue().getUser());
        assertEquals(UserAchievement.MAIOR_FAN_USUARIO, aviso.getValue().getAchievement().getType());
    }

    @Test
    void conquistaQueJaExistiaNaoAvisaDeNovo() {
        when(achievementRepository.findByUserAndTypeAndPersonTmdbId(ana, UserAchievement.MAIOR_FAN_USUARIO, 2L))
                .thenReturn(Optional.of(new UserAchievement(ana, UserAchievement.MAIOR_FAN_USUARIO, bia)));

        service.concederManual("ana", "MAIOR_FAN_USUARIO", "bia");

        verify(achievementRepository, never()).save(any());
        verify(notificationRepository, never()).save(any());
    }
}

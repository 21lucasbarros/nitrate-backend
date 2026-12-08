package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.BadgeDTO;
import com.lucasbarros.nitrate.entities.BadgeType;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserBadge;
import com.lucasbarros.nitrate.repositories.UserBadgeRepository;
import com.lucasbarros.nitrate.repositories.UserRepository;
import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// o VERIFICADO saiu do catálogo e não é mais concedível: quem marca a conta oficial é o backend
@ExtendWith(MockitoExtension.class)
class BadgeServiceTest {

    @Mock private UserBadgeRepository userBadgeRepository;
    @Mock private UserRepository userRepository;
    @InjectMocks private BadgeService badgeService;

    @Test
    void catalogoNaoTemVerificado() {
        List<String> tipos = badgeService.catalogo().stream().map(BadgeDTO::type).toList();
        assertFalse(tipos.contains("VERIFICADO"));
        assertTrue(tipos.contains("FUNDADOR"));
    }

    @Test
    void naoConcedeVerificado() {
        ValidacaoException erro = assertThrows(ValidacaoException.class,
                () -> badgeService.conceder("ana", "VERIFICADO", null));
        assertTrue(erro.getMessage().toLowerCase().contains("oficial"));
        verifyNoInteractions(userRepository);
        verify(userBadgeRepository, never()).save(any(UserBadge.class));
    }

    @Test
    void perfilNaoExibeVerificadoMesmoSeEstiverNoBanco() {
        User ana = new User("Ana", "ana", "ana@x.com", "hash");
        UserBadge fundador = new UserBadge(ana, BadgeType.FUNDADOR, null);
        UserBadge verificado = new UserBadge(ana, BadgeType.VERIFICADO, null);
        when(userBadgeRepository.findByUser(ana)).thenReturn(List.of(fundador, verificado));

        List<String> tipos = badgeService.doUsuario(ana).stream().map(BadgeDTO::type).toList();
        assertEquals(List.of("FUNDADOR"), tipos);
    }

    @Test
    void concedeOutrosSelosNormalmente() {
        User ana = new User("Ana", "ana", "ana@x.com", "hash");
        when(userRepository.findFirstByUsernameIgnoreCase("ana")).thenReturn(Optional.of(ana));
        when(userBadgeRepository.findByUserAndType(ana, "FUNDADOR")).thenReturn(Optional.empty());
        when(userBadgeRepository.save(any(UserBadge.class))).thenAnswer(inv -> inv.getArgument(0));

        assertEquals("FUNDADOR", badgeService.conceder("ana", "fundador", "primeira").type());
    }
}

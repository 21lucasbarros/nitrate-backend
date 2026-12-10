package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.UserSummaryDTO;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.repositories.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SocialServiceSearchTest {

    @Mock private UserRepository userRepository;
    @InjectMocks private SocialService socialService;

    @Test
    void buscaSemAcentoECaixaParaVisitante() {
        User jose = usuario(1L, "José Silva", "jose_silva");
        when(userRepository.pesquisar("jose", 10)).thenReturn(List.of(jose));

        List<UserSummaryDTO> resultados = socialService.pesquisarUsuarios("  José  ", null);

        assertEquals(1, resultados.size());
        assertEquals("jose_silva", resultados.getFirst().getUsername());
        verify(userRepository).pesquisar("jose", 10);
        verify(userRepository, never()).pesquisarSemBloqueados(anyString(), anyLong(), anyInt());
    }

    @Test
    void removeArrobaInicialENormalizaPontuacao() {
        User maria = usuario(2L, "Maria Clara", "maria_clara");
        when(userRepository.pesquisar("maria clara", 10)).thenReturn(List.of(maria));

        List<UserSummaryDTO> resultados = socialService.pesquisarUsuarios("@María_Clara", null);

        assertEquals(List.of("maria_clara"), resultados.stream().map(UserSummaryDTO::getUsername).toList());
        verify(userRepository).pesquisar("maria clara", 10);
    }

    @Test
    void usuarioAutenticadoFiltraBloqueiosNosDoisSentidos() {
        User eu = usuario(10L, "Ana", "ana");
        User jose = usuario(20L, "José", "jose");
        when(userRepository.pesquisarSemBloqueados("jose", 10L, 10)).thenReturn(List.of(jose));

        List<UserSummaryDTO> resultados = socialService.pesquisarUsuarios("jose", eu);

        assertEquals(List.of("jose"), resultados.stream().map(UserSummaryDTO::getUsername).toList());
        verify(userRepository).pesquisarSemBloqueados("jose", 10L, 10);
        verify(userRepository, never()).pesquisar(anyString(), anyInt());
    }

    @Test
    void ignoraTermoCurtoOuSoComPontuacaoECuringas() {
        assertTrue(socialService.pesquisarUsuarios("a", null).isEmpty());
        assertTrue(socialService.pesquisarUsuarios("@@@", null).isEmpty());
        assertTrue(socialService.pesquisarUsuarios("%_%", null).isEmpty());
        assertTrue(socialService.pesquisarUsuarios(null, null).isEmpty());
        verifyNoInteractions(userRepository);
    }

    @Test
    void limitaTamanhoDoTermoNormalizado() {
        String longo = "a".repeat(80);
        when(userRepository.pesquisar(eq("a".repeat(50)), eq(10))).thenReturn(List.of());

        socialService.pesquisarUsuarios(longo, null);

        verify(userRepository).pesquisar("a".repeat(50), 10);
    }

    private static User usuario(Long id, String nome, String username) {
        User u = new User(nome, username, username + "@example.com", "hash");
        u.setId(id);
        return u;
    }
}

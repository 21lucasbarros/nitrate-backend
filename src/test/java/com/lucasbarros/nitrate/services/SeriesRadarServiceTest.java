package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.entities.User;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeriesRadarServiceTest {

    private static User user(long id) {
        User u = new User("u" + id, "u" + id, "u" + id + "@x.com", "hash");
        u.setId(id);
        return u;
    }

    private static Object[] registro(User user, int temporada, int episodio) {
        return new Object[]{user, temporada, episodio};
    }

    @Test
    void posicaoOrdenaPorTemporadaDepoisEpisodio() {
        assertTrue(SeriesRadarService.posicao(2, 10) > SeriesRadarService.posicao(2, 9));
        assertTrue(SeriesRadarService.posicao(3, 1) > SeriesRadarService.posicao(2, 99));
    }

    @Test
    void avisaQuemParouAntesDoEpisodioNovo() {
        User ana = user(1);
        List<User> avisados = SeriesRadarService.acompanhando(
                List.of(registro(ana, 2, 4), registro(ana, 2, 5)), 2, 6);
        assertEquals(List.of(ana), avisados);
    }

    @Test
    void naoAvisaQuemJaRegistrouOEpisodioOuPassouDele() {
        User ana = user(1);
        User bia = user(2);
        List<User> avisados = SeriesRadarService.acompanhando(
                List.of(registro(ana, 2, 6), registro(bia, 2, 3), registro(bia, 2, 8)), 2, 6);
        assertTrue(avisados.isEmpty());
    }

    @Test
    void avisaQuemEstaNaTemporadaAnteriorMasNaoQuemLargouASerie() {
        User emDia = user(1);
        User largou = user(2);
        List<User> avisados = SeriesRadarService.acompanhando(
                List.of(registro(emDia, 2, 10), registro(largou, 1, 3)), 3, 2);
        assertEquals(List.of(emDia), avisados);
    }
}

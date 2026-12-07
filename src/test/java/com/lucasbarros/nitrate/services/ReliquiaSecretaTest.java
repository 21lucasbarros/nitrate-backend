package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.services.ReliquiaSecreta.Registro;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReliquiaSecretaTest {

    private static final LocalDate DIA = LocalDate.of(2026, 3, 1);

    private static Registro visto(long tmdbId, LocalDate dia) {
        return new Registro(tmdbId, null, dia, false);
    }

    @Test
    void reliquiaPelaColecao() {
        assertEquals(ReliquiaSecreta.MUADDIB, ReliquiaSecreta.daColecao(726871L).orElseThrow());
        assertTrue(ReliquiaSecreta.daColecao(10194L).isEmpty());
    }

    @Test
    void muaddibPedeNotaEmTodos() {
        List<Long> duna = List.of(438631L, 693134L);
        assertTrue(ReliquiaSecreta.MUADDIB.cumpre(duna,
                List.of(new Registro(438631L, 4.5, DIA, false), new Registro(693134L, 5.0, DIA, false))));
        // um sem nota (mesmo com outro registro com nota de outro filme) não vale
        assertFalse(ReliquiaSecreta.MUADDIB.cumpre(duna,
                List.of(new Registro(438631L, 4.5, DIA, false), new Registro(693134L, null, DIA, false))));
    }

    @Test
    void pilulaVermelhaNaOrdemDeLancamento() {
        List<Long> matrix = List.of(603L, 604L, 605L);
        assertTrue(ReliquiaSecreta.PILULA_VERMELHA.cumpre(matrix,
                List.of(visto(603, DIA), visto(604, DIA), visto(605, DIA.plusDays(2)))));
        assertFalse(ReliquiaSecreta.PILULA_VERMELHA.cumpre(matrix,
                List.of(visto(603, DIA), visto(604, DIA.plusDays(3)), visto(605, DIA.plusDays(2)))));
        // conta a primeira vez: rever o primeiro depois não atrapalha
        assertTrue(ReliquiaSecreta.PILULA_VERMELHA.cumpre(matrix,
                List.of(visto(603, DIA), visto(603, DIA.plusDays(9)), visto(604, DIA.plusDays(1)), visto(605, DIA.plusDays(2)))));
        // faltando um, não
        assertFalse(ReliquiaSecreta.PILULA_VERMELHA.cumpre(matrix, List.of(visto(603, DIA), visto(604, DIA))));
    }

    @Test
    void euSouSeuPaiSoATrilogiaOriginal() {
        List<Long> starWars = List.of(11L, 1891L, 1892L, 1893L);
        assertTrue(ReliquiaSecreta.EU_SOU_SEU_PAI.cumpre(starWars, List.of(visto(11, DIA), visto(1891, DIA), visto(1892, DIA))));
        assertFalse(ReliquiaSecreta.EU_SOU_SEU_PAI.cumpre(starWars, List.of(visto(11, DIA), visto(1891, DIA), visto(1893, DIA))));
        assertEquals(3, ReliquiaSecreta.EU_SOU_SEU_PAI.filmes(starWars));
    }

    @Test
    void hobbitPedeATrilogiaDeNovo() {
        List<Long> sda = List.of(120L, 121L, 122L);
        assertTrue(ReliquiaSecreta.HOBBIT.cumpre(sda, List.of(visto(120, DIA), visto(120, DIA.plusDays(1)),
                new Registro(121L, null, DIA, true), visto(122, DIA), visto(122, DIA))));
        assertFalse(ReliquiaSecreta.HOBBIT.cumpre(sda, List.of(visto(120, DIA), visto(120, DIA), visto(121, DIA), visto(122, DIA))));
    }

    @Test
    void oitentaEOitoNoMesmoDia() {
        List<Long> bttf = List.of(105L, 165L, 196L);
        assertTrue(ReliquiaSecreta.OITENTA_E_OITO_MPH.cumpre(bttf,
                List.of(visto(105, DIA.minusYears(1)), visto(105, DIA), visto(165, DIA), visto(196, DIA))));
        assertFalse(ReliquiaSecreta.OITENTA_E_OITO_MPH.cumpre(bttf,
                List.of(visto(105, DIA), visto(165, DIA), visto(196, DIA.plusDays(1)))));
        assertFalse(ReliquiaSecreta.OITENTA_E_OITO_MPH.cumpre(bttf, List.of(visto(105, DIA), visto(165, DIA))));
    }
}

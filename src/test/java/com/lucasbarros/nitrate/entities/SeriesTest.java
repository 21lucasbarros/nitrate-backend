package com.lucasbarros.nitrate.entities;

import com.lucasbarros.nitrate.dto.SeriesDTO;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeriesTest {

    @Test
    void dtoExpoeFirstAirDateEReleased() {
        LocalDate estreia = LocalDate.now(Series.FUSO).plusMonths(3);
        Series serie = new Series();
        serie.setId(10L);
        serie.setTmdbId(20L);
        serie.setName("Série Futura");
        serie.setFirstAirDate(estreia);
        serie.setFirstAirYear(estreia.getYear());

        SeriesDTO dto = new SeriesDTO(serie);
        assertEquals(estreia, dto.firstAirDate());
        assertFalse(dto.released());
        assertEquals(estreia, dto.comPoster("/novo.jpg").firstAirDate());
    }

    @Test
    void semDataNemAnoSoMarcaNaoLancadaQuandoAnunciada() {
        Series semDados = new Series();
        assertTrue(semDados.jaEstreou());

        Series planejada = new Series();
        planejada.setStatus("Planned");
        assertFalse(planejada.jaEstreou());

        Series emProducao = new Series();
        emProducao.setStatus("In Production");
        assertFalse(emProducao.jaEstreou());
    }

    @Test
    void dataFuturaENaoLancadaEDeHojeJaEstreou() {
        LocalDate hoje = LocalDate.of(2026, 12, 10);

        Series hojeSerie = new Series();
        hojeSerie.setFirstAirDate(hoje);
        assertTrue(hojeSerie.jaEstreou(hoje));

        Series amanhaSerie = new Series();
        amanhaSerie.setFirstAirDate(hoje.plusDays(1));
        assertFalse(amanhaSerie.jaEstreou(hoje));
    }
}

package com.lucasbarros.nitrate.entities;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MovieTest {

    private static Movie estreandoEm(LocalDate estreia) {
        Movie filme = new Movie();
        filme.setReleaseDate(estreia);
        filme.setReleaseYear(estreia.getYear());
        return filme;
    }

    @Test
    void notaLiberaDuasSemanasAntesDaEstreia() {
        Movie filme = estreandoEm(LocalDate.now().plusDays(Movie.DIAS_PRE_ESTREIA));
        // pré-estreia: dá nota, mas para o resto (calendário, recomendações) ainda não estreou
        assertTrue(filme.notaLiberada());
        assertFalse(filme.jaEstreou());
        assertEquals(LocalDate.now(), filme.notaLiberadaEm());
    }

    @Test
    void maisDeDuasSemanasAntesAindaNao() {
        Movie filme = estreandoEm(LocalDate.now().plusDays(Movie.DIAS_PRE_ESTREIA + 1));
        assertFalse(filme.notaLiberada());
    }

    @Test
    void depoisDaEstreiaLiberada() {
        Movie filme = estreandoEm(LocalDate.now().minusDays(1));
        assertTrue(filme.notaLiberada());
        assertTrue(filme.jaEstreou());
    }

    @Test
    void semDataSegueOAno() {
        Movie anunciado = new Movie();
        assertFalse(anunciado.notaLiberada());
        assertNull(anunciado.notaLiberadaEm());

        Movie antigo = new Movie();
        antigo.setReleaseYear(1990);
        assertTrue(antigo.notaLiberada());

        Movie anoQueVem = new Movie();
        anoQueVem.setReleaseYear(LocalDate.now().getYear() + 1);
        assertFalse(anoQueVem.notaLiberada());
    }
}

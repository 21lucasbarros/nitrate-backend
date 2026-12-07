package com.lucasbarros.nitrate.dto;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PersonCreditDTOTest {

    @Test
    void documentarioEmQualquerCombinacao() {
        assertTrue(PersonCreditDTO.ehDocumentario(List.of(99)));
        assertTrue(PersonCreditDTO.ehDocumentario(List.of(99, 36)));
        assertTrue(PersonCreditDTO.ehDocumentario(List.of(10402, 99)));
    }

    @Test
    void musicaSoQuandoEOUnicoGenero() {
        // coletânea de clipes ou show
        assertTrue(PersonCreditDTO.ehDocumentario(List.of(10402)));
        // Whiplash (drama, música) e La La Land (comédia, drama, romance, música) são filmes
        assertFalse(PersonCreditDTO.ehDocumentario(List.of(18, 10402)));
        assertFalse(PersonCreditDTO.ehDocumentario(List.of(35, 18, 10749, 10402)));
    }

    @Test
    void semGeneroEFilme() {
        assertFalse(PersonCreditDTO.ehDocumentario(List.of()));
        assertFalse(PersonCreditDTO.ehDocumentario(List.of(80, 18, 53)));
    }
}

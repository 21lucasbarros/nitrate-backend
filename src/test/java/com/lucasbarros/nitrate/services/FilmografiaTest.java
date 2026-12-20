package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonCreditDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonDetailDTO;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FilmografiaTest {

    private static TmdbPersonDetailDTO pessoa(String departamento) {
        TmdbPersonDetailDTO pessoa = new TmdbPersonDetailDTO();
        pessoa.setKnownForDepartment(departamento);
        return pessoa;
    }

    private static TmdbPersonCreditDTO filme(long id, String estreia, Integer... generos) {
        TmdbPersonCreditDTO credito = new TmdbPersonCreditDTO();
        credito.setId(id);
        credito.setReleaseDate(estreia);
        credito.setGenreIds(List.of(generos));
        return credito;
    }

    @Test
    void diretorContaSoOQueDirigiu() {
        // Tarantino: as pontas como ator não entram no progresso nem na conquista
        PersonService.Filmografia filmografia = new PersonService.Filmografia(pessoa("Directing"),
                List.of(filme(1, "1994-10-14"), filme(2, "1992-09-02")),
                List.of(filme(2, "1992-09-02"), filme(3, "1996-01-19"), filme(4, "2007-04-06")));

        assertTrue(filmografia.ehDiretor());
        assertEquals(Set.of(1L, 2L), filmografia.lancados());
    }

    @Test
    void atorContaSoOndeAtuou() {
        PersonService.Filmografia filmografia = new PersonService.Filmografia(pessoa("Acting"),
                List.of(filme(1, "2020-01-01")),
                List.of(filme(2, "2017-10-01"), filme(3, "2021-09-15")));

        assertFalse(filmografia.ehDiretor());
        assertEquals(Set.of(2L, 3L), filmografia.lancados());
    }

    @Test
    void foraDaAtuacaoQuemDirigiuContaComoDiretor() {
        // James Gunn está como "Writing" no TMDB
        PersonService.Filmografia filmografia = new PersonService.Filmografia(pessoa("Writing"),
                List.of(filme(1, "2014-07-30")), List.of(filme(2, "2010-01-01")));

        assertTrue(filmografia.ehDiretor());
        assertEquals(Set.of(1L), filmografia.lancados());
    }

    @Test
    void deixaDeForaOsAnunciadosEOsDocumentarios() {
        PersonService.Filmografia filmografia = new PersonService.Filmografia(pessoa("Directing"),
                List.of(filme(1, "1994-10-14"), filme(2, "2999-01-01"), filme(3, ""), filme(4, "2019-05-01", 99)),
                List.of());

        assertEquals(Set.of(1L), filmografia.lancados());
    }
}

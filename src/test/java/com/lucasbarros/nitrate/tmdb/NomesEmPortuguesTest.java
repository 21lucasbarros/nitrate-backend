package com.lucasbarros.nitrate.tmdb;

import com.lucasbarros.nitrate.tmdb.dto.TmdbCastMemberDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCreditsDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCrewMemberDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonCreditDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonDetailDTO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NomesEmPortuguesTest {

    @Test
    void tituloSemTraducaoQuandoRepeteOOriginalNumaLinguaQueNaoEPortuguesNemIngles() {
        assertTrue(NomesEmPortugues.faltaTitulo("해피 엔드", "해피 엔드", "ko"));
        assertTrue(NomesEmPortugues.faltaTitulo("Titane", "Titane", "fr"));
        assertFalse(NomesEmPortugues.faltaTitulo("Sol Secreto", "밀양", "ko"));
        assertFalse(NomesEmPortugues.faltaTitulo("Oppenheimer", "Oppenheimer", "en"));
        assertFalse(NomesEmPortugues.faltaTitulo("Cidade de Deus", "Cidade de Deus", "pt"));
        // sem o original, só o alfabeto diz
        assertTrue(NomesEmPortugues.faltaTitulo("가능한 사랑", null, null));
        assertFalse(NomesEmPortugues.faltaTitulo("Amor Possível", null, null));
    }

    @Test
    void pessoaSemTraducaoQuandoONomeNaoELatino() {
        assertTrue(NomesEmPortugues.faltaNome("이창동"));
        assertTrue(NomesEmPortugues.faltaNome("Γιώργος Λάνθιμος"));
        assertFalse(NomesEmPortugues.faltaNome("Sul Kyung-gu"));
        assertFalse(NomesEmPortugues.faltaNome("Pedro Almodóvar"));
    }

    @Test
    void completaTituloElencoEDirecaoComOInglesSoNoQueFicouSemTraducao() {
        TmdbMovieDetailDTO pt = filme("Amor Possível", elenco(membro(1L, "전도연"), membro(2L, "Sul Kyung-gu")), diretor(9L, "이창동"));
        TmdbMovieDetailDTO en = filme("Possible Love", elenco(membro(1L, "Jeon Do-yeon"), membro(2L, "Sol Kyung-gu")), diretor(9L, "Lee Chang-dong"));

        assertTrue(NomesEmPortugues.falta(pt));
        NomesEmPortugues.completar(pt, en);

        assertEquals("Amor Possível", pt.getTitle()); // já tinha tradução em português
        assertEquals("Jeon Do-yeon", pt.getCredits().getCast().get(0).getName());
        assertEquals("Sul Kyung-gu", pt.getCredits().getCast().get(1).getName()); // latino: fica o de pt-BR
        assertEquals("Lee Chang-dong", pt.getCredits().getCrew().get(0).getName());
        assertFalse(NomesEmPortugues.falta(pt));
    }

    @Test
    void completaONomeDaPessoaEOsTitulosDaFilmografia() {
        TmdbPersonDetailDTO pt = pessoa("전도연", credito(10L, "Sol Secreto", "밀양"), credito(11L, "해피 엔드", "해피 엔드"));
        TmdbPersonDetailDTO en = pessoa("Jeon Do-yeon", credito(10L, "Secret Sunshine", "밀양"), credito(11L, "Happy End", "해피 엔드"));

        NomesEmPortugues.completar(pt, en);

        assertEquals("Jeon Do-yeon", pt.getName());
        assertEquals("Sol Secreto", pt.getMovieCredits().getCast().get(0).getTitle());
        assertEquals("Happy End", pt.getMovieCredits().getCast().get(1).getTitle());
    }

    private static TmdbMovieDetailDTO filme(String titulo, List<TmdbCastMemberDTO> elenco, TmdbCrewMemberDTO diretor) {
        TmdbMovieDetailDTO filme = new TmdbMovieDetailDTO();
        filme.setTitle(titulo);
        filme.setOriginalTitle("가능한 사랑");
        filme.setOriginalLanguage("ko");
        TmdbCreditsDTO creditos = new TmdbCreditsDTO();
        creditos.setCast(elenco);
        creditos.setCrew(new ArrayList<>(List.of(diretor)));
        filme.setCredits(creditos);
        return filme;
    }

    private static List<TmdbCastMemberDTO> elenco(TmdbCastMemberDTO... membros) {
        return new ArrayList<>(List.of(membros));
    }

    private static TmdbCastMemberDTO membro(Long id, String nome) {
        TmdbCastMemberDTO membro = new TmdbCastMemberDTO();
        membro.setId(id);
        membro.setName(nome);
        return membro;
    }

    private static TmdbCrewMemberDTO diretor(Long id, String nome) {
        TmdbCrewMemberDTO membro = new TmdbCrewMemberDTO();
        membro.setId(id);
        membro.setName(nome);
        membro.setJob("Director");
        return membro;
    }

    private static TmdbPersonDetailDTO pessoa(String nome, TmdbPersonCreditDTO... filmes) {
        TmdbPersonDetailDTO pessoa = new TmdbPersonDetailDTO();
        pessoa.setName(nome);
        pessoa.getMovieCredits().setCast(new ArrayList<>(List.of(filmes)));
        return pessoa;
    }

    private static TmdbPersonCreditDTO credito(Long id, String titulo, String original) {
        TmdbPersonCreditDTO credito = new TmdbPersonCreditDTO();
        credito.setId(id);
        credito.setTitle(titulo);
        credito.setOriginalTitle(original);
        credito.setOriginalLanguage("ko");
        return credito;
    }
}

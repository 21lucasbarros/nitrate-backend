package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.entities.Franchise;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FranchiseServiceTest {

    @Test
    void tiraOColecaoDoNome() {
        assertEquals("Toy Story", FranchiseService.nomeDeExibicao("Toy Story: Coleção"));
        assertEquals("Duna", FranchiseService.nomeDeExibicao("Duna - Coleção"));
        assertEquals("O Senhor dos Anéis", FranchiseService.nomeDeExibicao("O Senhor dos Anéis: Coleção"));
        assertEquals("Alien", FranchiseService.nomeDeExibicao("Alien Collection"));
        assertEquals("Harry Potter", FranchiseService.nomeDeExibicao("Harry Potter (Coleção)"));
        assertEquals("Shrek", FranchiseService.nomeDeExibicao("Shrek Coleção"));
    }

    @Test
    void semColecaoNoNomeFicaIgual() {
        assertEquals("O Cavaleiro das Trevas", FranchiseService.nomeDeExibicao("O Cavaleiro das Trevas"));
        // "Coleção" no meio do nome não é o sufixo do TMDB
        assertEquals("Coleção Invisível", FranchiseService.nomeDeExibicao("Coleção Invisível"));
    }

    @Test
    void soColecaoNaoSome() {
        assertEquals("Coleção", FranchiseService.nomeDeExibicao("Coleção"));
    }

    @Test
    void enderecoSemAcentoNemColecao() {
        assertEquals("o-senhor-dos-aneis", FranchiseService.base(franquia(1L, "O Senhor dos Anéis: Coleção")));
        assertEquals("toy-story", FranchiseService.base(franquia(2L, "Toy Story: Coleção")));
        // sem letras latinas, usa o id
        assertEquals("franquia-3", FranchiseService.base(franquia(3L, "ゴジラ")));
    }

    @Test
    void serieComONomeDaFranquia() {
        assertTrue(FranchiseService.pertenceAFranquia("Duna: A Profecia", "Duna"));
        assertTrue(FranchiseService.pertenceAFranquia("Alien: Earth", "Alien"));
        assertTrue(FranchiseService.pertenceAFranquia("O Senhor dos Anéis: Os Anéis de Poder", "O Senhor dos Anéis"));
        // o TMDB escreve a franquia com "&" e a série com "e"
        assertTrue(FranchiseService.pertenceAFranquia("Velozes e Furiosos: Espiões do Asfalto", "Velozes & Furiosos"));
        assertTrue(FranchiseService.pertenceAFranquia("Star Wars - Visions", "Star Wars"));
        // um ano depois do nome, como nos filmes ("Blade Runner 2049")
        assertTrue(FranchiseService.pertenceAFranquia("Blade Runner 2099", "Blade Runner"));
    }

    @Test
    void serieComONomeIgualEOutraAdaptacao() {
        // a minissérie "Duna" de 2000 e a série "Harry Potter" da HBO não continuam os filmes
        assertFalse(FranchiseService.pertenceAFranquia("Duna", "Duna"));
        assertFalse(FranchiseService.pertenceAFranquia("Harry Potter", "Harry Potter"));
    }

    @Test
    void serieQueSoComecaParecido() {
        // os resultados soltos da busca: nomes que só contêm ou começam com a mesma palavra
        assertFalse(FranchiseService.pertenceAFranquia("Resident Alien", "Alien"));
        assertFalse(FranchiseService.pertenceAFranquia("Duna World News", "Duna"));
        assertFalse(FranchiseService.pertenceAFranquia("Filhos de Duna - O Império Arrakis", "Duna"));
        assertFalse(FranchiseService.pertenceAFranquia("Toy Story Treats", "Toy Story"));
        assertFalse(FranchiseService.pertenceAFranquia("Alienígenas do Passado", "Alien"));
        // número que não é ano: o anime "Alien 9" não tem nada a ver com a franquia
        assertFalse(FranchiseService.pertenceAFranquia("Alien 9", "Alien"));
    }

    private static Franchise franquia(Long id, String nome) {
        Franchise f = new Franchise(nome);
        f.setId(id);
        return f;
    }
}

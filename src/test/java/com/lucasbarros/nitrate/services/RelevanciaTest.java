package com.lucasbarros.nitrate.services;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

// a nota de um nome para o termo: só o texto, em faixas que não se misturam
class RelevanciaTest {

    @Test
    void nomeExatoValeOMaximo() {
        assertEquals(Relevancia.EXATO, Relevancia.pontuar("Interestelar", "Interestelar"));
        assertEquals(Relevancia.EXATO, Relevancia.pontuar("martin scorsese", "Martin Scorsese"));
    }

    @Test
    void ignoraAcentoCaixaEPontuacao() {
        assertEquals(Relevancia.EXATO, Relevancia.pontuar("ficcao cientifica", "Ficção científica"));
        assertEquals(Relevancia.EXATO, Relevancia.pontuar("INGRID GUIMARAES", "Ingrid Guimarães"));
        assertEquals(Relevancia.EXATO, Relevancia.pontuar("thats my boy", "That's My Boy"));
        assertEquals(Relevancia.EXATO, Relevancia.pontuar("velozes e furiosos 7", "Velozes e Furiosos 7"));
    }

    @Test
    void valeOTituloQueMaisCorresponde() {
        // buscou pelo original: o título traduzido não atrapalha
        assertEquals(Relevancia.EXATO, Relevancia.pontuar("interstellar", "Interestelar", "Interstellar"));
        assertEquals(Relevancia.EXATO, Relevancia.pontuar("the godfather", "O Poderoso Chefão", "The Godfather"));
    }

    @Test
    void outroNomeDizPorQualTituloAchou() {
        List<String> nomes = List.of("Um Sonho de Liberdade", "The Shawshank Redemption", "Cadena perpetua", "Les Évadés");
        assertEquals("Cadena perpetua", Relevancia.outroNome("cadena perpetua", "Um Sonho de Liberdade", nomes));
        assertEquals("The Shawshank Redemption", Relevancia.outroNome("shawshank", "Um Sonho de Liberdade", nomes));
        assertEquals("Les Évadés", Relevancia.outroNome("les evades", "Um Sonho de Liberdade", nomes));
    }

    @Test
    void semOutroNomeQuandoOExibidoBasta() {
        List<String> nomes = List.of("Interestelar", "Interstellar");
        assertNull(Relevancia.outroNome("interestelar", "Interestelar", nomes));
        // ainda digitando: os dois começam igual, o exibido basta
        assertNull(Relevancia.outroNome("inter", "Interestelar", nomes));
        assertNull(Relevancia.outroNome("batman", "Interestelar", nomes), "nenhum nome bate");
        assertEquals("Interstellar", Relevancia.outroNome("interstellar", "Interestelar", nomes));
    }

    @Test
    void comecarComOTermoVemLogoDepoisDoExato() {
        double comeca = Relevancia.pontuar("star wars", "Star Wars: O Despertar da Força");
        assertTrue(comeca >= Relevancia.COMECA && comeca < Relevancia.EXATO, "começa com: " + comeca);
    }

    @Test
    void palavrasInteirasEmQualquerPosicao() {
        double sobrenome = Relevancia.pontuar("nolan", "Christopher Nolan");
        assertTrue(sobrenome >= Relevancia.PALAVRAS && sobrenome < Relevancia.COMECA, "sobrenome: " + sobrenome);
        double invertido = Relevancia.pontuar("nolan christopher", "Christopher Nolan");
        assertTrue(invertido >= Relevancia.PALAVRAS && invertido < Relevancia.COMECA, "invertido: " + invertido);
    }

    @Test
    void prefixoDeQuemAindaEstaDigitando() {
        double prefixo = Relevancia.pontuar("interes", "Interestelar");
        assertTrue(prefixo >= Relevancia.PREFIXO && prefixo < Relevancia.PALAVRAS, "prefixo: " + prefixo);
    }

    @Test
    void toleraErroDeDigitacao() {
        double troca = Relevancia.pontuar("interstelar", "Interestelar");
        assertTrue(troca >= Relevancia.MINIMA && troca <= Relevancia.PARECIDO, "uma letra a menos: " + troca);
        double sobrenome = Relevancia.pontuar("martin scorcese", "Martin Scorsese");
        assertTrue(sobrenome >= Relevancia.MINIMA, "sobrenome com erro: " + sobrenome);
        double nome = Relevancia.pontuar("cristopher nolan", "Christopher Nolan");
        assertTrue(nome >= Relevancia.MINIMA, "nome com erro: " + nome);
    }

    @Test
    void semelhancaDeLongeNaoConta() {
        // o mesmo primeiro nome não faz de outra pessoa um resultado
        assertTrue(Relevancia.pontuar("martin scorcese", "Martin Freeman") < Relevancia.MINIMA);
        assertEquals(0, Relevancia.pontuar("interestelar", "Breaking Bad"));
    }

    @Test
    void pedacoNoMeioDoNomeValePouco() {
        double meio = Relevancia.pontuar("ring", "O Senhor dos Anéis: Lord of the Rings");
        assertTrue(meio >= Relevancia.MINIMA && meio < Relevancia.PREFIXO, "no meio: " + meio);
        // duas letras no meio do nome é acaso
        assertTrue(Relevancia.pontuar("ar", "Star Wars") < Relevancia.MINIMA);
    }

    @Test
    void nomeMaisCurtoGanhaDentroDaMesmaFaixa() {
        assertTrue(Relevancia.pontuar("duna", "Duna: Parte Dois") > Relevancia.pontuar("duna", "Duna: Parte Dois - Edição Estendida do Diretor"));
        assertTrue(Relevancia.pontuar("bond", "James Bond") > Relevancia.pontuar("bond", "James Bond: Licença para Matar"));
    }

    @Test
    void asFaixasNaoSeMisturam() {
        // exato > começa com > palavras inteiras > prefixo > parecido / no meio
        List<Double> notas = List.of(
                Relevancia.pontuar("toy story", "Toy Story"),
                Relevancia.pontuar("toy story", "Toy Story 2: Uma Aventura Muito Longa Mesmo"),
                Relevancia.pontuar("story", "Toy Story"),
                Relevancia.pontuar("toy st", "Toy Story"),
                Relevancia.pontuar("toy stroy", "Toy Story"));
        for (int i = 1; i < notas.size(); i++) {
            assertTrue(notas.get(i - 1) > notas.get(i), "fora de ordem: " + notas);
        }
    }

    @Test
    void nomesVaziosOuNulosSaoIgnorados() {
        assertEquals(0, Relevancia.pontuar("duna", Arrays.asList(null, "")));
        assertEquals(Relevancia.EXATO, Relevancia.pontuar("duna", Arrays.asList(null, "Duna")));
        assertEquals(0, Relevancia.pontuar("  ", "Duna"));
    }

    @Test
    void pontuarPessoaValorizaSobrenomeENomeInvertido() {
        double exato = Relevancia.pontuarPessoa("Martin Scorsese", "Martin Scorsese");
        double invertido = Relevancia.pontuarPessoa("Scorsese Martin", "Martin Scorsese");
        double sobrenome = Relevancia.pontuarPessoa("Scorsese", "Martin Scorsese");
        double sobrenomeComposto = Relevancia.pontuarPessoa("De Niro", "Robert De Niro");
        double primeiroNome = Relevancia.pontuarPessoa("Martin", "Martin Scorsese");
        double prefixoSobrenome = Relevancia.pontuarPessoa("scors", "Martin Scorsese");
        double tituloComecaCom = Relevancia.pontuar("Scorsese", "Scorsese Shorts");

        assertEquals(Relevancia.EXATO, exato);
        assertEquals(Relevancia.NOME_INVERTIDO, invertido);
        assertTrue(sobrenome >= Relevancia.SOBRENOME && sobrenome < Relevancia.EXATO, "sobrenome: " + sobrenome);
        assertTrue(sobrenomeComposto >= Relevancia.SOBRENOME && sobrenomeComposto < Relevancia.EXATO, "composto: " + sobrenomeComposto);
        assertTrue(sobrenome > tituloComecaCom, "sobrenome (" + sobrenome + ") deve superar título parcial (" + tituloComecaCom + ")");
        assertTrue(sobrenome > primeiroNome, "sobrenome (" + sobrenome + ") deve superar primeiro nome (" + primeiroNome + ")");
        assertTrue(primeiroNome >= Relevancia.PRIMEIRO_NOME && primeiroNome < Relevancia.SOBRENOME);
        assertTrue(prefixoSobrenome >= Relevancia.PREFIXO && prefixoSobrenome < Relevancia.PALAVRAS);
    }

    @Test
    void pontuarPessoaSobrenomeVencePrimeiroNomeParaMesmoTermo() {
        assertTrue(Relevancia.pontuarPessoa("Nolan", "Christopher Nolan")
                > Relevancia.pontuarPessoa("Nolan", "Nolan North"));
    }
}

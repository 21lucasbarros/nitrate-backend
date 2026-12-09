package com.lucasbarros.nitrate.services;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * O quanto um nome (título traduzido, título original, nome de pessoa, de franquia ou de gênero)
 * corresponde ao que foi digitado, de 0 a 1. Só o texto conta: popularidade não entra. Cada nível
 * fica numa faixa própria, e dentro dela o nome mais curto (mais perto do termo) vale um pouco mais:
 *
 * <ul>
 *   <li>1: o nome é o termo ("interestelar" em "Interestelar")</li>
 *   <li>0,8 a 0,9: o nome começa com o termo ("star wars" em "Star Wars: O Despertar da Força")</li>
 *   <li>0,7 a 0,8: o termo são palavras inteiras do nome ("nolan" em "Christopher Nolan")</li>
 *   <li>0,6 a 0,7: o nome começa com o termo no meio de uma palavra (ainda digitando: "interes")</li>
 *   <li>0,45 a 0,6: parecido, com erro de digitação ("interstelar"), pela semelhança do BuscaTolerante</li>
 *   <li>0,45 a 0,55: o termo aparece no meio do nome</li>
 * </ul>
 */
final class Relevancia {

    static final double EXATO = 1.0;
    static final double COMECA = 0.8;
    static final double PALAVRAS = 0.7;
    static final double PREFIXO = 0.6;
    static final double CONTEM = 0.45;
    static final double PARECIDO = 0.6;
    // abaixo disso a semelhança é coincidência ("martin freeman" para "martin scorcese")
    static final double SEMELHANCA_MINIMA = 0.75;
    // nota mínima de um resultado que veio só pelo nome: qualquer nível acima de nada
    static final double MINIMA = CONTEM;
    // com menos letras, achar o termo no meio do nome é acaso ("ar" em "Star Wars")
    private static final int CONTEM_LETRAS_MIN = 3;
    // largura de cada faixa: quanto o nome mais curto ganha
    private static final double FAIXA = 0.1;

    private Relevancia() {
    }

    /** a nota do nome que mais corresponde ao termo; nomes nulos ou vazios são ignorados */
    static double pontuar(String termo, Collection<String> nomes) {
        String alvo = BuscaTolerante.normalizar(termo == null ? "" : termo);
        if (alvo.isEmpty()) return 0;
        double melhor = 0;
        for (String nome : nomes) {
            if (nome == null) continue;
            melhor = Math.max(melhor, pontuarNormalizado(alvo, BuscaTolerante.normalizar(nome)));
        }
        return melhor;
    }

    static double pontuar(String termo, String... nomes) {
        return pontuar(termo, Arrays.asList(nomes));
    }

    /**
     * O nome pelo qual o resultado foi achado quando não é o que mostramos ("Cadena perpetua" ou "The
     * Shawshank Redemption" para Um Sonho de Liberdade): dos `outros`, o que mais corresponde ao
     * termo, se corresponde mais que o `exibido`. Nulo se o exibido já explica o resultado.
     */
    static String outroNome(String termo, String exibido, Collection<String> outros) {
        String alvo = BuscaTolerante.normalizar(termo == null ? "" : termo);
        if (alvo.isEmpty() || outros == null) return null;
        String doExibido = exibido == null ? "" : BuscaTolerante.normalizar(exibido);
        double aSuperar = pontuarNormalizado(alvo, doExibido);
        String melhor = null;
        double melhorNota = 0;
        for (String nome : outros) {
            if (nome == null) continue;
            String normalizado = BuscaTolerante.normalizar(nome);
            if (normalizado.equals(doExibido)) continue;
            double nota = pontuarNormalizado(alvo, normalizado);
            if (nota > melhorNota) {
                melhor = nome.trim();
                melhorNota = nota;
            }
        }
        return melhorNota >= MINIMA && melhorNota > aSuperar ? melhor : null;
    }

    private static double pontuarNormalizado(String alvo, String nome) {
        if (nome.isEmpty()) return 0;
        if (nome.equals(alvo)) return EXATO;

        double proporcao = Math.min(1, (double) alvo.length() / nome.length());
        if (nome.startsWith(alvo + " ")) return COMECA + FAIXA * proporcao;
        if (palavrasInteiras(alvo, nome)) return PALAVRAS + FAIXA * proporcao;
        if (nome.startsWith(alvo)) return PREFIXO + FAIXA * proporcao;

        // o erro de digitação pode valer mais que um pedaço do termo perdido no meio do nome
        double nota = alvo.length() >= CONTEM_LETRAS_MIN && nome.contains(alvo) ? CONTEM + FAIXA * proporcao : 0;
        double semelhanca = BuscaTolerante.semelhanca(alvo, List.of(nome));
        if (semelhanca >= SEMELHANCA_MINIMA) nota = Math.max(nota, PARECIDO * semelhanca);
        return nota;
    }

    // todas as palavras do termo estão no nome, em qualquer ordem ("nolan christopher")
    private static boolean palavrasInteiras(String alvo, String nome) {
        Set<String> doNome = Arrays.stream(nome.split(" ")).collect(Collectors.toSet());
        return Arrays.stream(alvo.split(" ")).allMatch(doNome::contains);
    }
}

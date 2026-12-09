package com.lucasbarros.nitrate.services;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Busca no TMDB que tolera uma palavra diferente do título. O TMDB procura o termo em todos os
 * títulos (o traduzido, o original e os alternativos), mas exige que cada palavra bata: "esse é o
 * meu garoto" não acha "Este é o Meu Garoto", e um erro de digitação zera a busca. Quando nada do
 * que veio se parece com o termo, tentamos variações (sem pontuação, trocando esse/este, sem uma
 * das palavras) em paralelo e ordenamos tudo pela semelhança do título com o que foi digitado.
 * Antes disso, quem pede busca os nomes em outras línguas dos resultados que não se parecem com o
 * termo (o TMDB não os devolve na busca).
 */
final class BuscaTolerante {

    // abaixo disso o melhor resultado não é o que a pessoa procurou, e vale tentar as variações
    private static final double SEMELHANCA_BOA = 0.8;
    // resultado que só veio de uma variação precisa ao menos lembrar o termo (tirar uma palavra traz muito ruído)
    private static final double SEMELHANCA_MINIMA = 0.55;
    private static final int VARIACOES_MAX = 6;
    private static final int RESULTADOS_MAX = 20;
    // de quantos resultados diretos (os primeiros do TMDB) pedimos os nomes em outras línguas
    static final int OUTRAS_LINGUAS_MAX = 5;

    // demonstrativos que as pessoas trocam entre si sem perceber
    private static final Map<String, String> TROCAS = Map.ofEntries(
            Map.entry("esse", "este"), Map.entry("este", "esse"),
            Map.entry("essa", "esta"), Map.entry("esta", "essa"),
            Map.entry("esses", "estes"), Map.entry("estes", "esses"),
            Map.entry("essas", "estas"), Map.entry("estas", "essas"),
            Map.entry("isso", "isto"), Map.entry("isto", "isso"),
            Map.entry("nesse", "neste"), Map.entry("neste", "nesse"),
            Map.entry("nessa", "nesta"), Map.entry("nesta", "nessa"),
            Map.entry("desse", "deste"), Map.entry("deste", "desse"),
            Map.entry("dessa", "desta"), Map.entry("desta", "dessa"),
            Map.entry("nisso", "nisto"), Map.entry("nisto", "nisso"),
            Map.entry("disso", "disto"), Map.entry("disto", "disso"));

    private BuscaTolerante() {
    }

    static <T> List<T> pesquisar(String termo, Function<String, List<T>> buscar,
                                 Function<T, Long> id, Function<T, List<String>> titulos) {
        return pesquisar(termo, buscar, id, titulos, null);
    }

    /**
     * @param buscar           a busca no TMDB para um termo
     * @param id               o id do TMDB, para não repetir o que veio em mais de uma variação
     * @param titulos          os títulos de um resultado (traduzido e original) para comparar com o termo
     * @param completarTitulos acrescenta aos `titulos` de alguns resultados os nomes deles em outras
     *                         línguas (TitulosAlternativos); null para não acrescentar
     */
    static <T> List<T> pesquisar(String termo, Function<String, List<T>> buscar,
                                 Function<T, Long> id, Function<T, List<String>> titulos,
                                 Consumer<List<T>> completarTitulos) {
        List<T> diretos = buscar.apply(termo);
        String alvo = normalizar(termo);
        if (alvo.isEmpty()) return diretos;

        // o TMDB acha o título por qualquer nome dele, mas só devolve o traduzido e o original: um
        // resultado direto que não se parece com o termo provavelmente bateu por um nome em outra
        // língua ("Cadena perpetua"). Com os outros nomes dele, ele vale pelo que bateu de verdade, e
        // não precisamos das variações (que o mandariam para o fim da lista)
        if (completarTitulos != null) {
            List<T> estranhos = diretos.stream()
                    .filter(resultado -> semelhanca(alvo, titulos.apply(resultado)) < SEMELHANCA_BOA)
                    .limit(OUTRAS_LINGUAS_MAX)
                    .toList();
            if (!estranhos.isEmpty()) completarTitulos.accept(estranhos);
        }
        if (melhor(diretos, alvo, titulos) >= SEMELHANCA_BOA) {
            return diretos;
        }

        List<List<T>> dasVariacoes = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<List<T>>> pendentes = new ArrayList<>();
            for (String variacao : variacoes(termo)) {
                pendentes.add(executor.submit(() -> buscar.apply(variacao)));
            }
            for (Future<List<T>> pendente : pendentes) {
                try {
                    dasVariacoes.add(pendente.get());
                } catch (Exception e) {
                    // uma variação que falhou não derruba a busca: fica o que as outras trouxeram
                }
            }
        }

        // os diretos ficam mesmo parecendo pouco com o termo; das variações, só o que lembra o termo
        Map<Long, T> unicos = new LinkedHashMap<>();
        for (T resultado : diretos) unicos.putIfAbsent(id.apply(resultado), resultado);
        for (List<T> lista : dasVariacoes) {
            for (T resultado : lista) {
                if (!unicos.containsKey(id.apply(resultado)) && semelhanca(alvo, titulos.apply(resultado)) >= SEMELHANCA_MINIMA) {
                    unicos.put(id.apply(resultado), resultado);
                }
            }
        }

        // ordenação estável: empate mantém a ordem do TMDB (que já pesa a popularidade)
        Map<T, Double> notas = new LinkedHashMap<>();
        for (T resultado : unicos.values()) notas.put(resultado, semelhanca(alvo, titulos.apply(resultado)));
        return notas.keySet().stream()
                .sorted(Comparator.comparingDouble((T resultado) -> notas.get(resultado)).reversed())
                .limit(RESULTADOS_MAX)
                .toList();
    }

    /** as outras formas de escrever o termo, da mais provável para a menos */
    static List<String> variacoes(String termo) {
        Set<String> variacoes = new LinkedHashSet<>();
        String limpo = normalizar(termo);
        String[] palavras = limpo.split(" ");

        // sem acentos e sem pontuação ("thats my boy" para "That's My Boy")
        variacoes.add(limpo);

        String[] trocadas = Arrays.stream(palavras).map(p -> TROCAS.getOrDefault(p, p)).toArray(String[]::new);
        variacoes.add(String.join(" ", trocadas));

        // sem uma das palavras, que pode estar errada ou diferente do título; as mais longas primeiro,
        // porque tirar "o" ou "de" quase nunca muda o que o TMDB acha
        if (palavras.length >= 2) {
            List<Integer> posicoes = new ArrayList<>();
            for (int i = 0; i < palavras.length; i++) posicoes.add(i);
            posicoes.sort(Comparator.comparingInt((Integer i) -> palavras[i].length()).reversed());
            for (int posicao : posicoes) {
                List<String> restantes = new ArrayList<>(Arrays.asList(palavras));
                restantes.remove(posicao);
                String semUma = String.join(" ", restantes);
                if (semUma.length() >= 3) variacoes.add(semUma);
            }
        }

        variacoes.remove(termo.trim().toLowerCase(Locale.ROOT));
        return variacoes.stream().limit(VARIACOES_MAX).toList();
    }

    private static <T> double melhor(List<T> resultados, String alvo, Function<T, List<String>> titulos) {
        double melhor = 0;
        for (T resultado : resultados) melhor = Math.max(melhor, semelhanca(alvo, titulos.apply(resultado)));
        return melhor;
    }

    /** de 0 a 1, o quanto o termo (já normalizado) se parece com o mais parecido dos títulos */
    static double semelhanca(String alvo, List<String> titulos) {
        double melhor = 0;
        for (String titulo : titulos) {
            if (titulo == null) continue;
            melhor = Math.max(melhor, semelhanca(alvo, normalizar(titulo)));
        }
        return melhor;
    }

    private static double semelhanca(String alvo, String titulo) {
        if (titulo.isEmpty()) return 0;
        // a pessoa ainda está digitando o começo do título
        if (titulo.startsWith(alvo)) return 1;

        String[] doAlvo = alvo.split(" ");
        String[] doTitulo = titulo.split(" ");
        double soma = 0;
        for (String palavra : doAlvo) {
            double melhorPalavra = 0;
            for (String doT : doTitulo) melhorPalavra = Math.max(melhorPalavra, palavrasParecidas(palavra, doT));
            soma += melhorPalavra;
        }
        double cobertura = soma / doAlvo.length;
        // um título com muitas palavras a mais que o termo pesa um pouco menos
        double proporcao = Math.min(1, (double) doAlvo.length / doTitulo.length);
        return cobertura * (0.85 + 0.15 * proporcao);
    }

    private static double palavrasParecidas(String a, String b) {
        if (a.equals(b)) return 1;
        // a última palavra pode estar pela metade
        if (a.length() >= 3 && b.startsWith(a)) return 0.95;
        int maior = Math.max(a.length(), b.length());
        return 1 - (double) distancia(a, b) / maior;
    }

    // distância de Levenshtein: quantas letras inserir, tirar ou trocar para ir de uma palavra à outra
    private static int distancia(String a, String b) {
        int[] anterior = new int[b.length() + 1];
        int[] atual = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) anterior[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            atual[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int troca = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                atual[j] = Math.min(Math.min(atual[j - 1] + 1, anterior[j] + 1), anterior[j - 1] + troca);
            }
            int[] tmp = anterior;
            anterior = atual;
            atual = tmp;
        }
        return anterior[b.length()];
    }

    /** minúsculas, sem acentos, sem apóstrofo ("that's" vira "thats") e sem a outra pontuação */
    static String normalizar(String texto) {
        String semAcentos = Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return semAcentos.toLowerCase(Locale.ROOT)
                .replaceAll("['’`´]", "")
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim();
    }
}

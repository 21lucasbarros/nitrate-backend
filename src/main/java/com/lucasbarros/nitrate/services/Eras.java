package com.lucasbarros.nitrate.services;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Eras de uma franquia: quando o mesmo personagem protagoniza a maioria dos filmes com atores
 * diferentes (James Bond, Batman, Homem-Aranha), a franquia se divide pelo ator. Sem isso (Toy
 * Story, Duna, X-Men), não há eras. Só a regra, sem TMDB: o elenco principal de cada filme vem de
 * fora.
 *
 * O personagem é reconhecido pelos nomes dele, e não por um só: o TMDB escreve "Batman / Bruce
 * Wayne" num filme, "Bruce Wayne / Batman" noutro e só "Bruce Wayne" num terceiro. A partir do nome
 * que mais protagoniza, juntam-se os outros que aparecem com ele ("Clark Kent / Kal-El" traz Kal-El
 * para o Superman). Papel de voz não é interpretação (as animações e as vozes das crianças de
 * Charlie Brown não viram eras).
 *
 * Uma era é de um ator, não de uma continuidade: Keaton, Kilmer e Clooney são três eras do mesmo
 * Batman de 1989 a 1997, e Norton e Ruffalo, do mesmo Hulk do MCU. A continuidade fica nas sagas do
 * catálogo; a era só divide quem viveu o papel.
 */
public final class Eras {

    // abaixo disso não é um personagem recorrente, é coincidência
    static final int MINIMO_FILMES_DO_PERSONAGEM = 3;
    // "Laura / X-23" e "Logan / X-24" não são o mesmo; um nome de uma ou duas letras casa com tudo
    private static final int LETRAS_MIN = 3;
    // o que vem entre parênteses ou barras e não é nome do personagem
    private static final Set<String> FORA_DO_NOME = Set.of("voice", "uncredited", "archive footage", "singing voice",
            "credit only", "cameo", "motion capture", "narrator", "himself", "herself", "self");
    private static final Pattern VOZ = Pattern.compile("\\bvoice\\b", Pattern.CASE_INSENSITIVE);

    private Eras() {
    }

    /** alguém do elenco principal de um filme (os primeiros dos créditos, em ordem) */
    public record Ator(Long tmdbId, String nome, String fotoPath, String personagem) {}

    /** os filmes de um ator no papel, em ordem de lançamento; `ator` nulo junta os que não têm (ex.: anunciado, sem elenco) */
    public record Era(Ator ator, List<Long> filmes) {}

    /** sem saber o que já estreou e sem personagem declarado: todos contam como lançados */
    public static List<Era> dividir(List<Long> ordem, Map<Long, List<Ator>> elencos) {
        return dividir(ordem, elencos, new HashSet<>(ordem), List.of());
    }

    /**
     * `ordem`: os filmes em ordem de lançamento; `elencos`: o elenco principal de cada um;
     * `lancados`: os que já estrearam (quem só tem filme anunciado ainda não é era, vai para os
     * próximos). `personagem`: os nomes do personagem, quando o catálogo diz qual é (o Coringa e o
     * Hulk raramente são o primeiro dos créditos); vazio, sai do elenco: o nome que mais protagoniza,
     * desde que protagonize mais da metade dos filmes. Vazio se não há um personagem recorrente feito
     * por mais de um ator.
     */
    public static List<Era> dividir(List<Long> ordem, Map<Long, List<Ator>> elencos, Set<Long> lancados,
                                    List<String> personagem) {
        Map<Long, List<Ator>> vivos = new HashMap<>();
        for (Long filme : ordem) {
            vivos.put(filme, elencos.getOrDefault(filme, List.of()).stream().filter(a -> !voz(a.personagem())).toList());
        }

        Set<String> nomes = new LinkedHashSet<>();
        personagem.forEach(p -> nomes.addAll(nomes(p)));
        boolean declarado = !nomes.isEmpty();
        if (!declarado) {
            Map<String, Integer> contagem = new LinkedHashMap<>();
            for (Long filme : ordem) {
                Ator primeiro = protagonista(filme, elencos, vivos);
                if (primeiro != null) nomes(primeiro.personagem()).forEach(n -> contagem.merge(n, 1, Integer::sum));
            }
            Optional<Map.Entry<String, Integer>> maisFrequente = contagem.entrySet().stream().max(Map.Entry.comparingByValue());
            if (maisFrequente.isEmpty() || maisFrequente.get().getValue() < MINIMO_FILMES_DO_PERSONAGEM) return List.of();
            nomes.add(maisFrequente.get().getKey());
        }

        // junta os outros nomes de quem faz o personagem ("Clark Kent / Kal-El"), até não mudar mais
        boolean mudou = true;
        while (mudou) {
            mudou = false;
            for (Long filme : ordem) {
                for (Ator ator : vivos.get(filme)) {
                    Set<String> dele = nomes(ator.personagem());
                    if (casa(dele, nomes) && !nomes.containsAll(dele)) {
                        nomes.addAll(dele);
                        mudou = true;
                    }
                }
            }
        }

        // sem o catálogo dizer, o personagem tem de protagonizar a maior parte da franquia: em Planeta
        // dos Macacos o César é o primeiro em metade dos filmes, e a franquia não é dele
        if (!declarado) {
            long comElenco = ordem.stream().filter(f -> !elencos.getOrDefault(f, List.of()).isEmpty()).count();
            long protagoniza = ordem.stream().map(f -> protagonista(f, elencos, vivos))
                    .filter(a -> a != null && casa(nomes(a.personagem()), nomes)).count();
            if (protagoniza < MINIMO_FILMES_DO_PERSONAGEM || protagoniza * 2 <= comElenco) return List.of();
        }

        // cada filme vai para quem faz o personagem nele (às vezes não é o primeiro dos créditos)
        Map<Long, Ator> atores = new LinkedHashMap<>();
        Map<Long, List<Long>> porAtor = new LinkedHashMap<>();
        List<Long> semAtor = new ArrayList<>();
        for (Long filme : ordem) {
            Optional<Ator> quem = vivos.get(filme).stream()
                    .filter(a -> a.tmdbId() != null && casa(nomes(a.personagem()), nomes))
                    .findFirst();
            if (quem.isPresent() && lancados.contains(filme)) {
                atores.putIfAbsent(quem.get().tmdbId(), quem.get());
                porAtor.computeIfAbsent(quem.get().tmdbId(), id -> new ArrayList<>()).add(filme);
            } else {
                semAtor.add(filme);
            }
        }
        if (atores.size() < 2) return List.of();

        List<Era> eras = new ArrayList<>();
        porAtor.forEach((id, filmes) -> eras.add(new Era(atores.get(id), List.copyOf(filmes))));
        if (!semAtor.isEmpty()) eras.add(new Era(null, List.copyOf(semAtor)));
        return eras;
    }

    // o primeiro dos créditos, se o papel dele não é de voz
    private static Ator protagonista(Long filme, Map<Long, List<Ator>> elencos, Map<Long, List<Ator>> vivos) {
        List<Ator> elenco = elencos.getOrDefault(filme, List.of());
        List<Ator> deCarne = vivos.getOrDefault(filme, List.of());
        return !elenco.isEmpty() && !deCarne.isEmpty() && elenco.getFirst() == deCarne.getFirst() ? elenco.getFirst() : null;
    }

    static boolean voz(String personagem) {
        return personagem != null && VOZ.matcher(personagem).find();
    }

    /**
     * Os nomes de um papel: "Batman (Bruce Wayne)" → batman e bruce wayne; "Bruce Wayne / The
     * Batman" → bruce wayne e batman. Sem acento, sem artigo, sem o que não é nome (voice, uncredited).
     */
    static Set<String> nomes(String personagem) {
        Set<String> nomes = new LinkedHashSet<>();
        if (personagem == null) return nomes;
        for (String parte : personagem.split("[/()]")) {
            String nome = chave(parte);
            if (nome.length() >= LETRAS_MIN && !FORA_DO_NOME.contains(nome)
                    && !nome.startsWith("voice") && !nome.startsWith("uncredited")) {
                nomes.add(nome);
            }
        }
        return nomes;
    }

    // algum nome de um casa com algum do outro
    private static boolean casa(Set<String> uns, Set<String> outros) {
        for (String um : uns) for (String outro : outros) if (mesmoNome(um, outro)) return true;
        return false;
    }

    /** "James Bond" e "Commander James Bond" são o mesmo: as palavras do mais curto, em sequência, no mais longo */
    static boolean mesmoNome(String a, String b) {
        List<String> curto = List.of(a.split(" "));
        List<String> longo = List.of(b.split(" "));
        if (curto.size() > longo.size()) {
            List<String> troca = curto;
            curto = longo;
            longo = troca;
        }
        return Collections.indexOfSubList(longo, curto) >= 0;
    }

    /** "The Batman" → "batman": sem acento, minúsculo, só letras e números, sem o artigo */
    static String chave(String nome) {
        if (nome == null) return "";
        String limpo = Normalizer.normalize(nome, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
        return limpo.startsWith("the ") ? limpo.substring(4) : limpo;
    }
}

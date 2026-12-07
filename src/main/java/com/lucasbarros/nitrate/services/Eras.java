package com.lucasbarros.nitrate.services;

import java.text.Normalizer;
import java.util.*;

/**
 * Eras de uma franquia: quando o mesmo personagem protagoniza a maioria dos filmes com atores
 * diferentes (James Bond, Jack Ryan), a franquia se divide pelo ator. Sem isso (Toy Story, Duna),
 * não há eras. Só a regra, sem TMDB: o elenco principal de cada filme vem de fora.
 */
public final class Eras {

    // abaixo disso não é um personagem recorrente, é coincidência
    static final int MINIMO_FILMES_DO_PERSONAGEM = 3;

    private Eras() {
    }

    /** alguém do elenco principal de um filme (os primeiros dos créditos, em ordem) */
    public record Ator(Long tmdbId, String nome, String fotoPath, String personagem) {}

    /** os filmes de um ator no papel, em ordem de lançamento; `ator` nulo junta os que não têm (ex.: anunciado, sem elenco) */
    public record Era(Ator ator, List<Long> filmes) {}

    /**
     * `ordem`: os filmes em ordem de lançamento; `elencos`: o elenco principal de cada um. Vazio se
     * a franquia não tem um personagem recorrente feito por mais de um ator.
     */
    public static List<Era> dividir(List<Long> ordem, Map<Long, List<Ator>> elencos) {
        // o personagem que mais protagoniza (o primeiro dos créditos)
        Map<String, Integer> contagem = new HashMap<>();
        for (Long filme : ordem) {
            List<Ator> elenco = elencos.getOrDefault(filme, List.of());
            if (elenco.isEmpty()) continue;
            String chave = chave(elenco.getFirst().personagem());
            if (!chave.isEmpty()) contagem.merge(chave, 1, Integer::sum);
        }
        Optional<Map.Entry<String, Integer>> maisFrequente = contagem.entrySet().stream().max(Map.Entry.comparingByValue());
        if (maisFrequente.isEmpty() || maisFrequente.get().getValue() < MINIMO_FILMES_DO_PERSONAGEM) return List.of();
        String personagem = maisFrequente.get().getKey();

        // cada filme vai para quem faz o personagem nele (às vezes não é o primeiro dos créditos)
        Map<Long, Ator> atores = new LinkedHashMap<>();
        Map<Long, List<Long>> porAtor = new LinkedHashMap<>();
        List<Long> semAtor = new ArrayList<>();
        for (Long filme : ordem) {
            Optional<Ator> quem = elencos.getOrDefault(filme, List.of()).stream()
                    .filter(a -> a.tmdbId() != null && mesmoPersonagem(chave(a.personagem()), personagem))
                    .findFirst();
            if (quem.isPresent()) {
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

    // "James Bond" e "Commander James Bond" são o mesmo; "Bond" sozinho também
    private static boolean mesmoPersonagem(String chave, String personagem) {
        return !chave.isEmpty() && (chave.contains(personagem) || personagem.contains(chave));
    }

    /** "James Bond / 007 (voice)" → "james bond": sem acento, só o primeiro papel, só letras */
    static String chave(String personagem) {
        if (personagem == null) return "";
        String primeiro = personagem.split("/")[0].replaceAll("\\(.*?\\)", "");
        return Normalizer.normalize(primeiro, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z]+", " ")
                .trim();
    }
}

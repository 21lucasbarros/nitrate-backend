package com.lucasbarros.nitrate.services;

import java.time.LocalDate;
import java.util.*;

/**
 * Relíquias secretas: em algumas franquias, um desafio além de ver todos os filmes, que só aparece
 * no perfil depois de conquistado. A franquia é a coleção do TMDB, pelo id; o nome e a descrição
 * de cada uma ficam no front, como os das relíquias comuns. `lancados` são os filmes já lançados
 * da saga, em ordem de lançamento.
 */
public enum ReliquiaSecreta {

    /** Duna, "Muad'Dib": todos os filmes, cada um com nota */
    MUADDIB(726871L) {
        @Override
        boolean cumpre(List<Long> lancados, Map<Long, List<Registro>> registros) {
            return lancados.size() >= 2 && lancados.stream()
                    .allMatch(id -> registros.getOrDefault(id, List.of()).stream().anyMatch(r -> r.nota() != null));
        }
    },

    /** Matrix, "Escolha a pílula vermelha": todos, vistos pela primeira vez na ordem de lançamento */
    PILULA_VERMELHA(2344L) {
        @Override
        boolean cumpre(List<Long> lancados, Map<Long, List<Registro>> registros) {
            if (lancados.size() < 2) return false;
            LocalDate anterior = LocalDate.MIN;
            for (Long id : lancados) {
                Optional<LocalDate> primeira = registros.getOrDefault(id, List.of()).stream()
                        .map(Registro::dia).filter(Objects::nonNull).min(Comparator.naturalOrder());
                if (primeira.isEmpty() || primeira.get().isBefore(anterior)) return false;
                anterior = primeira.get();
            }
            return true;
        }
    },

    /** Star Wars, "I Am Your Father": a trilogia original (episódios IV, V e VI) */
    EU_SOU_SEU_PAI(10L) {
        private static final List<Long> TRILOGIA_ORIGINAL = List.of(11L, 1891L, 1892L);

        @Override
        boolean cumpre(List<Long> lancados, Map<Long, List<Registro>> registros) {
            return TRILOGIA_ORIGINAL.stream().allMatch(registros::containsKey);
        }

        @Override
        int filmes(List<Long> lancados) { return TRILOGIA_ORIGINAL.size(); }
    },

    /**
     * O Senhor dos Anéis, "Um hobbit não tem pressa": a trilogia vista de novo (cada filme
     * registrado duas vezes ou marcado como revisto). O Nitrate não sabe qual versão a pessoa viu,
     * então a estendida não dá para conferir.
     */
    HOBBIT(119L) {
        @Override
        boolean cumpre(List<Long> lancados, Map<Long, List<Registro>> registros) {
            return lancados.size() >= 2 && lancados.stream().allMatch(id -> {
                List<Registro> doFilme = registros.getOrDefault(id, List.of());
                return doFilme.size() >= 2 || doFilme.stream().anyMatch(Registro::revisto);
            });
        }
    },

    /** De Volta para o Futuro, "88 MPH": a trilogia inteira no mesmo dia */
    OITENTA_E_OITO_MPH(264L) {
        @Override
        boolean cumpre(List<Long> lancados, Map<Long, List<Registro>> registros) {
            if (lancados.size() < 2) return false;
            Set<LocalDate> emComum = null;
            for (Long id : lancados) {
                Set<LocalDate> dias = new HashSet<>();
                registros.getOrDefault(id, List.of()).forEach(r -> { if (r.dia() != null) dias.add(r.dia()); });
                if (emComum == null) emComum = dias;
                else emComum.retainAll(dias);
                if (emComum.isEmpty()) return false;
            }
            return true;
        }
    };

    /** um registro da pessoa num filme da saga; `dia` é quando viu (ou quando registrou, sem a data) */
    public record Registro(Long tmdbId, Double nota, LocalDate dia, boolean revisto) {}

    private final Long colecao;

    ReliquiaSecreta(Long colecao) {
        this.colecao = colecao;
    }

    abstract boolean cumpre(List<Long> lancados, Map<Long, List<Registro>> registros);

    /** quantos filmes o desafio pede (o `films` da conquista) */
    int filmes(List<Long> lancados) { return lancados.size(); }

    public Long colecao() { return colecao; }

    public static Optional<ReliquiaSecreta> daColecao(Long colecao) {
        return Arrays.stream(values()).filter(r -> r.colecao.equals(colecao)).findFirst();
    }

    /** confere com os registros da pessoa nos filmes da saga, em qualquer ordem */
    public boolean cumpre(List<Long> lancados, Collection<Registro> registros) {
        Map<Long, List<Registro>> porFilme = new HashMap<>();
        registros.forEach(r -> porFilme.computeIfAbsent(r.tmdbId(), id -> new ArrayList<>()).add(r));
        return cumpre(lancados, porFilme);
    }
}

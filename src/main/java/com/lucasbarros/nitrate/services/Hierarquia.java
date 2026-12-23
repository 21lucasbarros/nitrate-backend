package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.services.CatalogoDeFranquias.Entrada;
import com.lucasbarros.nitrate.services.CatalogoDeFranquias.Tipo;
import com.lucasbarros.nitrate.services.CatalogoDeFranquias.Vinculo;
import com.lucasbarros.nitrate.services.CatalogoDeFranquias.Vizinha;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Onde fica cada conquista de franquia, para um universo não virar uma dúzia delas. O universo
 * compartilhado vale a relíquia; o que está dentro dele é capítulo: aparece na relíquia do universo,
 * com o progresso e a data, mas sem aviso no sino nem card próprio no perfil. Tudo sai da estrutura do
 * catálogo, sem nome de franquia no código:
 *
 * - parte de um UNIVERSO (Thor no MCU) ou franquia que é PARTE_DE um, direta ou indiretamente
 *   (Homem-Aranha (MCU), Batman (DCEU)): capítulo do universo mais próximo;
 * - franquia que APARECE_EM um universo: capítulo só se mais da metade dos filmes lançados estiver nele
 *   (o Hulk, com seis dos sete no MCU); o Homem-Aranha, com quatro de onze, continua relíquia;
 * - o resto (franquias, as sagas delas, as partes de uma franquia que não é universo) vale relíquia própria;
 * - uma franquia se divide em sagas e partes ou em eras, nunca nas duas: era só na franquia sem
 *   subdivisão (007). Nas outras, a era repetiria uma saga (Maguire é a trilogia de Raimi).
 *
 * Só a regra: os filmes lançados de cada conjunto vêm do FranchiseService.
 */
public final class Hierarquia {

    private Hierarquia() {
    }

    /** o universo de que a franquia é capítulo pela estrutura: o mais próximo na cadeia de PARTE_DE */
    public static Optional<Entrada> universoPelaEstrutura(CatalogoDeFranquias catalogo, Entrada franquia) {
        if (franquia.tipo() == Tipo.UNIVERSO) return Optional.empty();
        return catalogo.ancestrais(franquia).stream().filter(a -> a.tipo() == Tipo.UNIVERSO).findFirst();
    }

    /**
     * Os universos em que a franquia aparece (APARECE_EM), que a absorvem se tiverem mais da metade
     * dos filmes dela. Vazio se ela já é capítulo pela estrutura ou se é um universo.
     */
    public static List<Entrada> universosEmQueAparece(CatalogoDeFranquias catalogo, Entrada franquia) {
        if (franquia.tipo() == Tipo.UNIVERSO || universoPelaEstrutura(catalogo, franquia).isPresent()) return List.of();
        return catalogo.vizinhas(franquia).stream()
                .filter(v -> v.vinculo() == Vinculo.APPEARS_IN && v.franquia().tipo() == Tipo.UNIVERSO)
                .map(Vizinha::franquia)
                .toList();
    }

    /**
     * Quantos dos filmes da franquia estão no universo, de 0 a 1. Os dois conjuntos são de filmes
     * lançados e da série oficial, sem repetição (ids do TMDB); sem filme lançado, zero.
     */
    public static double sobreposicao(Set<Long> daFranquia, Set<Long> doUniverso) {
        if (daFranquia.isEmpty()) return 0;
        long dentro = daFranquia.stream().filter(doUniverso::contains).count();
        return (double) dentro / daFranquia.size();
    }

    /** mais da metade: metade exata não basta */
    public static boolean absorvida(Set<Long> daFranquia, Set<Long> doUniverso) {
        return sobreposicao(daFranquia, doUniverso) > 0.5;
    }

    /** as partes de um universo são capítulos dele; as de uma franquia valem relíquia própria (O Hobbit) */
    public static Optional<Entrada> universoDasPartes(Entrada dona) {
        return dona.tipo() == Tipo.UNIVERSO ? Optional.of(dona) : Optional.empty();
    }

    /** a franquia vale relíquias de era: é franquia (nem saga nem universo) e não tem partes nem sagas */
    public static boolean erasValem(CatalogoDeFranquias catalogo, Entrada franquia) {
        return franquia.tipo() == Tipo.FRANQUIA && franquia.partes().isEmpty() && catalogo.filhas(franquia).isEmpty();
    }
}

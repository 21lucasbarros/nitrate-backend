package com.lucasbarros.nitrate.dto;

import java.util.List;

/**
 * Página da franquia: a coleção do TMDB com todos os filmes em ordem de lançamento (os anunciados,
 * sem data, no fim) e as séries da franquia, em ordem de estreia. `name` já vem sem o "Coleção" do
 * TMDB ("Toy Story", e não "Toy Story: Coleção"). `eras` divide os filmes pelo ator do protagonista
 * quando ele muda (007); vazio nas outras franquias. `chronology`: os filmes e séries na ordem da
 * história, quando ela é outra (Alien, Star Wars); vazia nas outras, e quem não está nela fica fora
 * da linha do tempo (antologias, Legends). `catalog` e `relations` só nas franquias do catálogo
 * (ver CatalogoDeFranquias): nulo e vazia nas outras. `parts`: as séries juntadas a esta, cada uma
 * com a relíquia própria (Homem de Ferro no MCU, Animais Fantásticos em Harry Potter); vazia nas outras.
 */
public record FranchiseDTO(String slug, String name, Long tmdbCollectionId, String overview, String posterPath,
                           String backdropPath, List<Film> films, List<Show> series, List<Era> eras,
                           List<Chronology> chronology, Catalog catalog, List<Relation> relations, List<Part> parts) {

    /**
     * `id` e `slug` só existem se o filme já está no banco; `nitrateRating` é a média de 0,5 a 5.
     * `unofficial`: está na coleção, mas fora da série oficial (não conta no progresso nem nas conquistas).
     * `partOnly`: só de uma das partes, e não conta no progresso da franquia (Animais Fantásticos em
     * Harry Potter); conta no da parte.
     */
    public record Film(Long id, String slug, Long tmdbId, String title, Integer releaseYear, String releaseDate,
                       String posterPath, Double tmdbRating, Double nitrateRating, long nitrateRatings,
                       boolean unofficial, boolean partOnly) {}

    /** uma parte da franquia: o endereço da franquia que ela era, o nome e os filmes (tmdbIds, em ordem de lançamento) */
    public record Part(String slug, String name, List<Long> films) {}

    /** uma série da franquia; `id` e `slug` só existem se ela já está no banco */
    public record Show(Long id, String slug, Long tmdbId, String name, Integer firstAirYear, String posterPath,
                       Double nitrateRating, long nitrateRatings) {}

    /**
     * Os filmes de um ator no papel, em ordem de lançamento. `actorTmdbId` nulo: os filmes sem o
     * personagem no elenco (ex.: o próximo, ainda sem ator anunciado).
     */
    public record Era(Long actorTmdbId, String actorName, String actorSlug, String profilePath, String character,
                      List<Long> films) {}

    /** um título na ordem da história: `type` MOVIE (de `films`) ou SERIES (de `series`), pelo id do TMDB */
    public record Chronology(String type, Long tmdbId) {}

    /**
     * A ficha do catálogo. `type`: UNIVERSO, FRANQUIA ou SAGA; `source`: ORIGINAL, LIVRO, QUADRINHOS,
     * JOGO, BRINQUEDO, TV, MANGA_ANIME, ATRACAO ou OUTRA; `category`: a seção do catálogo.
     */
    public record Catalog(String type, String source, String category, String originalName, String studio,
                          List<String> genres) {}

    /**
     * Uma franquia ligada a esta, já do lado desta: PART_OF (os filmes desta estão nela), CONTAINS,
     * APPEARS_IN (parte dos filmes desta está no universo), FEATURES, SPIN_OFF_OF, HAS_SPIN_OFF,
     * SAME_UNIVERSE ou CROSSOVER.
     */
    public record Relation(String type, FranchiseSummaryDTO franchise) {}
}

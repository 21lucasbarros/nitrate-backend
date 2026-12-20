package com.lucasbarros.nitrate.dto;

import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.Series;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonCreditDTO;

import java.util.List;

// filme ou série na filmografia de uma pessoa. `id` só existe se já está no nosso banco
public class PersonCreditDTO {
    // abaixo disso a média do TMDB é ruído (um ou dois votos)
    private static final int VOTOS_MINIMOS_TMDB = 5;
    // gêneros de filme do TMDB: Documentary (99) e Music (10402)
    private static final int DOCUMENTARIO = 99;
    private static final int MUSICA = 10402;

    private Long id;
    private String slug;
    private Long tmdbId;
    private String title;
    private Integer releaseYear;
    private String releaseDate; // yyyy-mm-dd, para ordenar por lançamento
    private String posterPath;
    private String role; // personagem (elenco) ou função (equipe)
    private Integer billing; // só no elenco: posição nos créditos (0 = protagonista); null na equipe
    private Double tmdbRating; // 0 a 10; null com poucos votos
    private int tmdbVotes;
    private Double nitrateRating; // média de 0,5 a 5 das notas no Nitrate; null se ninguém deu nota
    private long nitrateRatings;
    private boolean documentary; // documentário, show ou coletânea de clipes: a página separa numa aba

    private Integer episodes; // só nas séries: em quantos episódios a pessoa aparece

    public PersonCreditDTO(TmdbPersonCreditDTO credito, Movie local, Double nitrateRating, long nitrateRatings) {
        this(credito, local == null ? null : local.getId(), local == null ? null : local.getSlug(), nitrateRating, nitrateRatings);
    }

    public PersonCreditDTO(TmdbPersonCreditDTO credito, Series local, Double nitrateRating, long nitrateRatings) {
        this(credito, local == null ? null : local.getId(), local == null ? null : local.getSlug(), nitrateRating, nitrateRatings);
        this.episodes = credito.getEpisodeCount();
    }

    private PersonCreditDTO(TmdbPersonCreditDTO credito, Long id, String slug, Double nitrateRating, long nitrateRatings) {
        this.id = id;
        this.slug = slug;
        this.tmdbId = credito.getId();
        this.title = credito.getTitle();
        this.posterPath = credito.getPosterPath();
        this.role = credito.getCharacter() != null ? credito.getCharacter() : credito.getJob();
        this.billing = credito.getOrder();
        String data = credito.getReleaseDate();
        this.releaseDate = data == null || data.isEmpty() ? null : data;
        this.releaseYear = data != null && data.length() >= 4 ? Integer.valueOf(data.substring(0, 4)) : null;
        this.tmdbVotes = credito.getVoteCount();
        this.tmdbRating = tmdbVotes >= VOTOS_MINIMOS_TMDB ? credito.getVoteAverage() : null;
        this.nitrateRating = nitrateRating;
        this.nitrateRatings = nitrateRatings;
        this.documentary = ehDocumentario(credito.getGenreIds());
    }

    /**
     * Documentário em qualquer combinação; música só quando é o único gênero (shows e coletâneas
     * de clipes, ex.: "Michael Jackson's Vision"). Musicais e filmes sobre música vêm com drama,
     * comédia etc. e continuam sendo filmes.
     */
    public static boolean ehDocumentario(List<Integer> generos) {
        return generos.contains(DOCUMENTARIO) || generos.equals(List.of(MUSICA));
    }

    public Long getId() { return id; }
    public String getSlug() { return slug; }
    public Long getTmdbId() { return tmdbId; }
    public String getTitle() { return title; }
    public Integer getReleaseYear() { return releaseYear; }
    public String getReleaseDate() { return releaseDate; }
    public String getPosterPath() { return posterPath; }
    public String getRole() { return role; }
    public Integer getBilling() { return billing; }
    public Double getTmdbRating() { return tmdbRating; }
    public int getTmdbVotes() { return tmdbVotes; }
    public Double getNitrateRating() { return nitrateRating; }
    public long getNitrateRatings() { return nitrateRatings; }
    public boolean isDocumentary() { return documentary; }
    public Integer getEpisodes() { return episodes; }
}

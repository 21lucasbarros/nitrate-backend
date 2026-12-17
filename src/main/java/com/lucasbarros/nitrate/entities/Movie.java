package com.lucasbarros.nitrate.entities;

import jakarta.persistence.*;
import org.hibernate.annotations.BatchSize;

import java.io.Serializable;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

@Entity
@BatchSize(size = 50) // em listas, as referências a esta entidade são carregadas em lotes (evita N+1)
@Table(name = "tb_movie")
public class Movie implements Serializable {
    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String title;

    private Integer releaseYear;

    private Double rating;

    @ManyToOne
    @JoinColumn(name = "director_id")
    private Director director;

    @ManyToOne
    @JoinColumn(name = "franchise_id")
    private Franchise franchise;

    // em listas de filmes, gêneros e elenco são carregados em lotes (evita uma consulta por filme)
    @BatchSize(size = 50)
    @ManyToMany
    @JoinTable(name = "tb_movie_genre",
            joinColumns = @JoinColumn(name = "movie_id"),
            inverseJoinColumns = @JoinColumn(name = "genre_id"))
    private Set<Genre> genres = new HashSet<>();

    @BatchSize(size = 50)
    @OneToMany(mappedBy = "movie", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<MovieCast> cast = new ArrayList<>();

    @BatchSize(size = 50)
    @ManyToMany
    @JoinTable(name = "tb_movie_keyword",
            joinColumns = @JoinColumn(name = "movie_id"),
            inverseJoinColumns = @JoinColumn(name = "keyword_id"))
    private Set<Keyword> keywords = new HashSet<>();

    @Column(unique = true)
    private Long tmdbId;

    private Integer voteCount;

    private Double popularity;

    @Column(length = 16)
    private String originalLanguage;

    private Integer runtime;

    // qualidade bayesiana pré-calculada em [0, 1] para ordenação indexada sem full-scan
    private Double qualityPrior;

    @Column(nullable = false, columnDefinition = "boolean not null default true")
    private boolean simDirty = true;

    @Column(length = 1000)
    private String overview;

    private String posterPath;

    // endereço legível: "superman-2025" (ver MovieSlugService)
    @Column(unique = true)
    private String slug;

    // já buscamos os filmes do diretor e do elenco principal deste filme? (ver GraphExpansionService)
    @Column(nullable = false, columnDefinition = "boolean not null default false")
    private boolean grafoExpandido;

    // estreia nos cinemas do Brasil (ou a estreia mundial, se o TMDB não tiver a data daqui)
    private LocalDate releaseDate;

    // Radar de Estreias (ver ReleaseRadarService): o que a última verificação encontrou.
    // nulo = nunca verificado; só a mudança de false para true gera aviso
    private Boolean radarNosCinemas;
    private Boolean radarNoStreaming;

    public Movie() {
    }

    public Movie(String title, Integer releaseYear, Double rating, Director director, Franchise franchise) {
        this.title = title;
        this.releaseYear = releaseYear;
        this.rating = rating;
        this.director = director;
        this.franchise = franchise;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public Integer getReleaseYear() {
        return releaseYear;
    }

    public void setReleaseYear(Integer releaseYear) {
        this.releaseYear = releaseYear;
    }

    public Double getRating() {
        return rating;
    }

    public void setRating(Double rating) {
        this.rating = rating;
    }

    public Director getDirector() {
        return director;
    }

    public void setDirector(Director director) {
        this.director = director;
    }

    public Franchise getFranchise() {
        return franchise;
    }

    public void setFranchise(Franchise franchise) {
        this.franchise = franchise;
    }

    public Set<Genre> getGenres() {
        return genres;
    }

    public void setGenres(Set<Genre> genres) {
        this.genres = genres;
    }

    public List<MovieCast> getCast() {
        return cast;
    }

    public void setCast(List<MovieCast> cast) {
        this.cast = cast;
    }

    public Long getTmdbId() {
        return tmdbId;
    }

    public void setTmdbId(Long tmdbId) {
        this.tmdbId = tmdbId;
    }

    public String getOverview() {
        return overview;
    }

    public void setOverview(String overview) {
        this.overview = overview;
    }

    public String getPosterPath() {
        return posterPath;
    }

    public void setPosterPath(String posterPath) {
        this.posterPath = posterPath;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }

    public boolean isGrafoExpandido() {
        return grafoExpandido;
    }

    public void setGrafoExpandido(boolean grafoExpandido) {
        this.grafoExpandido = grafoExpandido;
    }

    public LocalDate getReleaseDate() {
        return releaseDate;
    }

    public void setReleaseDate(LocalDate releaseDate) {
        this.releaseDate = releaseDate;
    }

    // fuso do Brasil: a data de estreia guardada é a do Brasil (evita virar o dia 3h antes em servidores UTC)
    static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");

    // sem a data, só o ano: um ano futuro é não lançado; o ano corrente fica no benefício da dúvida.
    // sem data nem ano é filme anunciado (o TMDB sempre tem a data de quem já estreou)
    public boolean jaEstreou() {
        return jaEstreou(LocalDate.now(FUSO));
    }

    public boolean jaEstreou(LocalDate hoje) {
        if (releaseDate != null) return !releaseDate.isAfter(hoje);
        return releaseYear != null && releaseYear <= hoje.getYear();
    }

    // a nota libera 2 semanas antes da estreia no Brasil, para quem foi a uma pré-estreia.
    // Separado de jaEstreou: o calendário, as recomendações e o sorteio continuam esperando a estreia
    public static final int DIAS_PRE_ESTREIA = 14;

    public LocalDate notaLiberadaEm() {
        return releaseDate == null ? null : releaseDate.minusDays(DIAS_PRE_ESTREIA);
    }

    public boolean notaLiberada() {
        LocalDate hoje = LocalDate.now(FUSO);
        if (releaseDate != null) return !notaLiberadaEm().isAfter(hoje);
        return jaEstreou(hoje);
    }

    public Boolean getRadarNosCinemas() {
        return radarNosCinemas;
    }

    public void setRadarNosCinemas(Boolean radarNosCinemas) {
        this.radarNosCinemas = radarNosCinemas;
    }

    public Boolean getRadarNoStreaming() {
        return radarNoStreaming;
    }

    public void setRadarNoStreaming(Boolean radarNoStreaming) {
        this.radarNoStreaming = radarNoStreaming;
    }

    public Set<Keyword> getKeywords() {
        return keywords;
    }

    public void setKeywords(Set<Keyword> keywords) {
        this.keywords = keywords;
    }

    public Integer getVoteCount() {
        return voteCount;
    }

    public void setVoteCount(Integer voteCount) {
        this.voteCount = voteCount;
    }

    public Double getPopularity() {
        return popularity;
    }

    public void setPopularity(Double popularity) {
        this.popularity = popularity;
    }

    public String getOriginalLanguage() {
        return originalLanguage;
    }

    public void setOriginalLanguage(String originalLanguage) {
        this.originalLanguage = originalLanguage;
    }

    public Integer getRuntime() {
        return runtime;
    }

    public void setRuntime(Integer runtime) {
        this.runtime = runtime;
    }

    public Double getQualityPrior() {
        return qualityPrior;
    }

    public void setQualityPrior(Double qualityPrior) {
        this.qualityPrior = qualityPrior;
    }

    public boolean isSimDirty() {
        return simDirty;
    }

    public void setSimDirty(boolean simDirty) {
        this.simDirty = simDirty;
    }

    /**
     * Nota de qualidade bayesiana em [0, 1]. Com poucos votos (ou sem vote_count), encolhe para
     * o prior neutro (6.5) para evitar que filmes obscuros com 2 votos nota 9.5 vençam clássicos.
     */
    public static double calcularQualityPrior(Double rating, Integer voteCount) {
        if (rating == null || rating <= 0.0) return 0.5;
        double votos = voteCount == null ? 60.0 : Math.max(0, voteCount);
        double priorMedia = 6.5;
        double pesoPrior = 250.0;
        double bayes = (votos * rating + pesoPrior * priorMedia) / (votos + pesoPrior);
        double norm = (bayes - 4.0) / 5.0; // 4.0 -> 0.0, 9.0 -> 1.0
        return Math.max(0.0, Math.min(1.0, Math.round(norm * 10_000.0) / 10_000.0));
    }

    public MovieCast findCastMember(String actorName) {
        for(MovieCast membro : cast) {
            if(membro.getActor().getName().equalsIgnoreCase(actorName)) {
                return membro;
            }
        }
        return null;
    }

    @Override
    public String toString() {
        return title + " (" + releaseYear + ")";
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Movie)) return false;
        Movie other = (Movie) o;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}

package com.lucasbarros.nitrate.dto;

import com.lucasbarros.nitrate.entities.Genre;
import com.lucasbarros.nitrate.entities.Movie;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

public class MovieDTO implements Serializable {
    private static final long serialVersionUID = 1L;

    private Long id;
    private String title;
    private Integer releaseYear;
    private Double rating;
    private String director;
    private String franchise;
    private String franchiseSlug; // endereço da página da franquia ("toy-story")
    private List<String> genres = new ArrayList<>();
    private String slug;
    private String posterPath;
    private String overview;
    private LocalDate releaseDate;
    private boolean released; // antes da estreia dá para registrar e curtir, mas não dar nota
    private boolean rateable; // a nota libera 2 semanas antes da estreia (pré-estreias)
    private LocalDate rateableFrom; // quando a nota libera; nulo sem data de estreia

    public MovieDTO() {
    }

    public MovieDTO(Movie entity) {
        id = entity.getId();
        title = entity.getTitle();
        releaseYear = entity.getReleaseYear();
        rating = entity.getRating();
        slug = entity.getSlug();
        posterPath = entity.getPosterPath();
        overview = entity.getOverview();
        releaseDate = entity.getReleaseDate();
        released = entity.jaEstreou();
        rateable = entity.notaLiberada();
        rateableFrom = entity.notaLiberadaEm();

        if(entity.getDirector() != null) {
            director = entity.getDirector().getName();
        }
        if(entity.getFranchise() != null) {
            franchise = entity.getFranchise().getName();
            franchiseSlug = entity.getFranchise().getSlug();
        }
        for(Genre genero : entity.getGenres()) {
            genres.add(genero.getName());
        }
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

    public String getDirector() {
        return director;
    }

    public void setDirector(String director) {
        this.director = director;
    }

    public String getFranchise() {
        return franchise;
    }

    public void setFranchise(String franchise) {
        this.franchise = franchise;
    }

    public String getFranchiseSlug() {
        return franchiseSlug;
    }

    public List<String> getGenres() {
        return genres;
    }

    public void setGenres(List<String> genres) {
        this.genres = genres;
    }

    public String getPosterPath() {
        return posterPath;
    }

    public void setPosterPath(String posterPath) {
        this.posterPath = posterPath;
    }

    public String getOverview() {
        return overview;
    }

    public void setOverview(String overview) {
        this.overview = overview;
    }

    public String getSlug() {
        return slug;
    }

    public LocalDate getReleaseDate() {
        return releaseDate;
    }

    public boolean isReleased() {
        return released;
    }

    public boolean isRateable() {
        return rateable;
    }

    public LocalDate getRateableFrom() {
        return rateableFrom;
    }
}

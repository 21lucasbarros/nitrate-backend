package com.lucasbarros.nitrate.entities;

import jakarta.persistence.*;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/**
 * O pôster que a pessoa escolheu, entre os do TMDB, para um filme no perfil dela (reviews, diário
 * e favoritos). Sem linha = o pôster do filme. Ver MoviePosterService.
 */
@Entity
@Table(name = "tb_user_movie_poster",
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "movie_id"}))
public class UserMoviePoster implements Serializable {
    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @ManyToOne(optional = false)
    @JoinColumn(name = "movie_id")
    private Movie movie;

    @Column(nullable = false)
    private String posterPath;

    private Instant updatedAt;

    public UserMoviePoster() {
    }

    public UserMoviePoster(User user, Movie movie, String posterPath) {
        this.user = user;
        this.movie = movie;
        this.posterPath = posterPath;
        this.updatedAt = Instant.now();
    }

    public Long getId() { return id; }
    public User getUser() { return user; }
    public Movie getMovie() { return movie; }
    public String getPosterPath() { return posterPath; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void setPosterPath(String posterPath) {
        this.posterPath = posterPath;
        this.updatedAt = Instant.now();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof UserMoviePoster)) return false;
        return Objects.equals(id, ((UserMoviePoster) o).id);
    }

    @Override
    public int hashCode() { return Objects.hash(id); }
}

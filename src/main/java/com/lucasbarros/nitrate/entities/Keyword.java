package com.lucasbarros.nitrate.entities;

import jakarta.persistence.*;
import org.hibernate.annotations.BatchSize;

import java.io.Serializable;
import java.util.Objects;

/** Palavra-chave temática do TMDB (ex.: neo-noir, time loop, heist, slow burn). */
@Entity
@BatchSize(size = 50)
@Table(name = "tb_keyword")
public class Keyword implements Serializable {
    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tmdb_id", nullable = false, unique = true)
    private Long tmdbId;

    @Column(nullable = false, length = 120)
    private String name;

    public Keyword() {
    }

    public Keyword(Long tmdbId, String name) {
        this.tmdbId = tmdbId;
        this.name = name;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTmdbId() {
        return tmdbId;
    }

    public void setTmdbId(Long tmdbId) {
        this.tmdbId = tmdbId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Keyword other)) return false;
        return Objects.equals(tmdbId, other.tmdbId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(tmdbId);
    }
}

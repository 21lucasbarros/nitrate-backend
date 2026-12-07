package com.lucasbarros.nitrate.entities;

import jakarta.persistence.*;
import org.hibernate.annotations.BatchSize;
import java.io.Serializable;
import java.util.Objects;

@Entity
@BatchSize(size = 50) // em listas, as referências a esta entidade são carregadas em lotes (evita N+1)
@Table(name = "tb_franchise")
public class Franchise implements Serializable {
    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String name;

    // endereço da página ("toy-story"); o índice único vem do V4
    @Column(length = 120)
    private String slug;

    // a coleção do TMDB, com todos os filmes da saga; nula até alguém abrir a página (ver FranchiseService)
    @Column(name = "tmdb_collection_id")
    private Long tmdbCollectionId;

    public Franchise() {
    }

    public Franchise(String name) {
        this.name = name;
    }

    public String getSlug() { return slug; }
    public void setSlug(String slug) { this.slug = slug; }
    public Long getTmdbCollectionId() { return tmdbCollectionId; }
    public void setTmdbCollectionId(Long tmdbCollectionId) { this.tmdbCollectionId = tmdbCollectionId; }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    @Override
    public boolean equals(Object o) {
        if(this == o) return true;
        if(!(o instanceof Franchise)) return false;
        Franchise other = (Franchise) o;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}

package com.lucasbarros.nitrate.entities;

import jakarta.persistence.*;

import java.io.Serializable;
import java.time.Instant;

/**
 * Conquista que o admin tirou pelo painel: a conferência automática não a concede de novo para a
 * mesma conta. A chave é a da conquista (tipo e assunto: a pessoa, a coleção da franquia ou o ator
 * da era). Conceder à mão pelo painel desfaz o bloqueio.
 */
@Entity
@Table(name = "tb_revoked_achievement",
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "type", "person_tmdb_id"}))
public class RevokedAchievement implements Serializable {
    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(nullable = false, length = 40)
    private String type;

    @Column(name = "person_tmdb_id", nullable = false)
    private Long personTmdbId;

    private Instant revokedAt = Instant.now();

    public RevokedAchievement() {}

    public RevokedAchievement(User user, String type, Long personTmdbId) {
        this.user = user;
        this.type = type;
        this.personTmdbId = personTmdbId;
    }

    public Long getId() { return id; }
    public User getUser() { return user; }
    public String getType() { return type; }
    public Long getPersonTmdbId() { return personTmdbId; }
    public Instant getRevokedAt() { return revokedAt; }
}

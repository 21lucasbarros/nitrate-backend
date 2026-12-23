package com.lucasbarros.nitrate.entities;

import jakarta.persistence.*;

import java.io.Serializable;
import java.time.Instant;

/**
 * Conquista que o admin tirou pelo painel: a conferência automática não a concede de novo para a
 * mesma conta. A chave é a da conquista (tipo e assunto: a pessoa, a coleção da franquia ou o ator
 * da era, com a franquia dela). Conceder à mão pelo painel desfaz o bloqueio.
 */
@Entity
// no banco (V21), índice único com COALESCE(franchise_tmdb_id, 0), como o de tb_user_achievement
@Table(name = "tb_revoked_achievement",
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "type", "person_tmdb_id", "franchise_tmdb_id"}))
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

    // só na era: a franquia dela. Nula nas outras e nas eras revogadas antes da V21, que bloqueiam o ator
    // em todas as franquias
    @Column(name = "franchise_tmdb_id")
    private Long franchiseTmdbId;

    private Instant revokedAt = Instant.now();

    public RevokedAchievement() {}

    public RevokedAchievement(User user, String type, Long personTmdbId) {
        this(user, type, personTmdbId, null);
    }

    public RevokedAchievement(User user, String type, Long personTmdbId, Long franchiseTmdbId) {
        this.user = user;
        this.type = type;
        this.personTmdbId = personTmdbId;
        this.franchiseTmdbId = franchiseTmdbId;
    }

    public Long getId() { return id; }
    public User getUser() { return user; }
    public String getType() { return type; }
    public Long getPersonTmdbId() { return personTmdbId; }
    public Long getFranchiseTmdbId() { return franchiseTmdbId; }
    public Instant getRevokedAt() { return revokedAt; }
}

package com.lucasbarros.nitrate.entities;

import jakarta.persistence.*;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/**
 * `blocker` bloqueou `blocked`. Vale para os dois lados: nenhum dos dois segue, curte ou comenta o
 * outro, e cada um deixa de ver as reviews, listas e comentários do outro.
 */
@Entity
@Table(name = "tb_user_block",
        uniqueConstraints = @UniqueConstraint(columnNames = {"blocker_id", "blocked_id"}),
        indexes = @Index(columnList = "blocked_id"))
public class UserBlock implements Serializable {
    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "blocker_id")
    private User blocker;

    @ManyToOne(optional = false)
    @JoinColumn(name = "blocked_id")
    private User blocked;

    private Instant createdAt = Instant.now();

    public UserBlock() {
    }

    public UserBlock(User blocker, User blocked) {
        this.blocker = blocker;
        this.blocked = blocked;
    }

    public Long getId() { return id; }
    public User getBlocker() { return blocker; }
    public User getBlocked() { return blocked; }
    public Instant getCreatedAt() { return createdAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof UserBlock)) return false;
        return Objects.equals(id, ((UserBlock) o).id);
    }

    @Override
    public int hashCode() { return Objects.hash(id); }
}

package com.lucasbarros.nitrate.entities;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.Objects;

/**
 * Link de confirmação de e-mail: o do cadastro (VERIFY) ou o da troca de e-mail (CHANGE, que leva o
 * endereço novo). Como na redefinição de senha, guarda só o SHA-256 do token: o token em si vai no
 * link do e-mail, então quem ler o banco não consegue usá-lo.
 */
@Entity
@Table(name = "tb_email_token")
public class EmailToken {

    public enum Purpose { VERIFY, CHANGE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Purpose purpose;

    @Column(nullable = false, unique = true, length = 64)
    private String tokenHash;

    // só na troca: o endereço que passa a valer quando o link for aberto
    @Column(length = 254)
    private String newEmail;

    @Column(nullable = false)
    private Instant expiresAt;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    public EmailToken() {
    }

    public EmailToken(User user, Purpose purpose, String tokenHash, String newEmail, Instant expiresAt) {
        this.user = user;
        this.purpose = purpose;
        this.tokenHash = tokenHash;
        this.newEmail = newEmail;
        this.expiresAt = expiresAt;
    }

    public Long getId() { return id; }
    public User getUser() { return user; }
    public Purpose getPurpose() { return purpose; }
    public String getTokenHash() { return tokenHash; }
    public String getNewEmail() { return newEmail; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getCreatedAt() { return createdAt; }

    public boolean expirado(Instant agora) {
        return !expiresAt.isAfter(agora);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof EmailToken)) return false;
        return Objects.equals(id, ((EmailToken) o).id);
    }

    @Override
    public int hashCode() { return Objects.hash(id); }
}

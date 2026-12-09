package com.lucasbarros.nitrate.entities;

import jakarta.persistence.*;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/**
 * Denúncia de um perfil, review, registro de série, lista ou comentário, para o admin revisar no
 * painel. Guarda uma cópia do texto denunciado e o endereço dele no site: a pessoa pode editar ou
 * apagar depois, e o admin ainda vê o que foi denunciado.
 */
@Entity
@Table(name = "tb_report", indexes = {
        @Index(columnList = "status, created_at"),
        @Index(columnList = "target_type, target_id"),
        @Index(columnList = "reported_user_id")
})
public class Report implements Serializable {
    private static final long serialVersionUID = 1L;

    public enum TargetType { USER, REVIEW, SERIES_REVIEW, REVIEW_COMMENT, SERIES_REVIEW_COMMENT, LIST, LIST_COMMENT }

    public enum Reason { SPAM, HARASSMENT, HATE, SEXUAL, VIOLENCE, SPOILER, OTHER }

    // OPEN: esperando o admin; DISMISSED: nada a fazer; REMOVED: o conteúdo foi apagado
    public enum Status { OPEN, DISMISSED, REMOVED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "reporter_id")
    private User reporter;

    // dono do conteúdo denunciado (no perfil, a própria pessoa)
    @ManyToOne(optional = false)
    @JoinColumn(name = "reported_user_id")
    private User reportedUser;

    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", nullable = false, length = 30)
    private TargetType targetType;

    // id da review, lista ou comentário; na denúncia de perfil, o id da própria pessoa
    @Column(name = "target_id", nullable = false)
    private Long targetId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Reason reason;

    @Column(length = 500)
    private String details;

    @Column(length = 2000)
    private String snapshot;

    @Column(length = 300)
    private String path;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.OPEN;

    @Column(name = "created_at")
    private Instant createdAt = Instant.now();

    private Instant resolvedAt;

    public Report() {
    }

    public Report(User reporter, User reportedUser, TargetType targetType, Long targetId, Reason reason,
                  String details, String snapshot, String path) {
        this.reporter = reporter;
        this.reportedUser = reportedUser;
        this.targetType = targetType;
        this.targetId = targetId;
        this.reason = reason;
        this.details = details;
        this.snapshot = snapshot;
        this.path = path;
    }

    public void resolver(Status status) {
        this.status = status;
        this.resolvedAt = Instant.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public User getReporter() { return reporter; }
    public User getReportedUser() { return reportedUser; }
    public TargetType getTargetType() { return targetType; }
    public Long getTargetId() { return targetId; }
    public Reason getReason() { return reason; }
    public String getDetails() { return details; }
    public String getSnapshot() { return snapshot; }
    public String getPath() { return path; }
    public Status getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getResolvedAt() { return resolvedAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Report)) return false;
        return Objects.equals(id, ((Report) o).id);
    }

    @Override
    public int hashCode() { return Objects.hash(id); }
}

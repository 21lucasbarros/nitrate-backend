package com.lucasbarros.nitrate.entities;

import jakarta.persistence.*;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/**
 * Conquista do perfil, ganha assistindo filmes (ao contrário dos selos, que o admin concede).
 * Hoje existem a filmografia completa de uma pessoa e a "Maior fã" (para superfãs escolhidos a
 * dedo, que ganham um card especial). O assunto pode ser uma pessoa do TMDB ou um usuário do
 * Nitrate; guardamos uma cópia do nome e da foto (como nos favoritos) para a aba de conquistas
 * não depender do TMDB. A conquista fica mesmo que a pessoa lance filmes novos depois: `films` é
 * quantos eram quando foi conquistada.
 */
@Entity
// a chave no banco (V21) é um índice único com COALESCE(franchise_tmdb_id, 0): a mesma conta pode ter a
// era do mesmo ator em duas franquias; nas outras conquistas a franquia é nula e a chave fica como antes
@Table(name = "tb_user_achievement",
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "type", "person_tmdb_id", "franchise_tmdb_id"}))
public class UserAchievement implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String FILMOGRAFIA_COMPLETA = "FILMOGRAFIA_COMPLETA";
    // conquista especial de quem completou a filmografia de um superfã (ex.: Robert Pattinson)
    public static final String MAIOR_FAN = "MAIOR_FAN";
    // maior fã de uma conta do Nitrate; o id guardado em personTmdbId é o do usuário
    public static final String MAIOR_FAN_USUARIO = "MAIOR_FAN_USUARIO";
    // todos os filmes lançados de uma franquia; personTmdbId é o id da coleção no TMDB, o nome é o
    // da franquia ("Toy Story") e personProfilePath o pôster da coleção
    public static final String FRANQUIA_COMPLETA = "FRANQUIA_COMPLETA";
    // relíquia secreta de uma franquia (ver ReliquiaSecreta), com um critério além de ver tudo; os
    // campos são os mesmos da FRANQUIA_COMPLETA, e `films` é quantos filmes o critério pede
    public static final String RELIQUIA_SECRETA = "RELIQUIA_SECRETA";
    // todos os filmes de uma era da franquia (ver Eras: o 007 de Daniel Craig). Aqui o assunto é o
    // ator (personTmdbId, nome e foto dele) e a franquia fica em franchiseTmdbId
    public static final String ERA_COMPLETA = "ERA_COMPLETA";

    /** as conquistas de franquia, que o perfil chama de relíquias */
    public static boolean ehReliquia(String type) {
        return FRANQUIA_COMPLETA.equals(type) || RELIQUIA_SECRETA.equals(type) || ERA_COMPLETA.equals(type);
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    // texto livre, e não enum, pelo mesmo motivo do tb_user_badge: tipos novos sem mexer no banco
    @Column(nullable = false, length = 40)
    private String type;

    @Column(name = "person_tmdb_id", nullable = false)
    private Long personTmdbId;

    @Column(nullable = false)
    private String personName;

    private String personProfilePath;

    // quando o assunto é uma conta do Nitrate: o @ e a foto de quem é o ídolo
    private String subjectUsername;
    private String subjectAvatar;

    // só na ERA_COMPLETA: a coleção do TMDB da franquia (nas outras relíquias ela já é o personTmdbId)
    @Column(name = "franchise_tmdb_id")
    private Long franchiseTmdbId;

    // só na FRANQUIA_COMPLETA de um capítulo de universo (ver Hierarquia: Thor no MCU): a chave da relíquia
    // do universo. Nula na relíquia própria. O capítulo não avisa no sino nem tem card próprio no perfil
    @Column(name = "chapter_of")
    private Long chapterOf;

    // a era que deixou de valer (a franquia se divide em sagas, ver Hierarquia): fica guardada, com a data em
    // que foi conquistada, mas sai do perfil e da raridade. Nula nas que valem
    @Column(name = "retired_at")
    private Instant retiredAt;

    @Column(nullable = false)
    private int films;

    // a pessoa pode tirar a conquista do perfil; para quem visita, ela some
    @Column(nullable = false)
    private boolean hidden = false;

    private Instant achievedAt = Instant.now();

    public UserAchievement() {
    }

    public UserAchievement(User user, String type, Long personTmdbId, String personName, String personProfilePath, int films) {
        this.user = user;
        this.type = type;
        this.personTmdbId = personTmdbId;
        this.personName = personName;
        this.personProfilePath = personProfilePath;
        this.films = films;
    }

    /** era completa de uma franquia: o ator é o assunto, e a franquia vai junto */
    public static UserAchievement era(User user, Long colecao, Long atorTmdbId, String ator, String fotoPath, int films) {
        UserAchievement conquista = new UserAchievement(user, ERA_COMPLETA, atorTmdbId, ator, fotoPath, films);
        conquista.franchiseTmdbId = colecao;
        return conquista;
    }

    /** a coleção do TMDB de uma relíquia: na de era fica à parte, nas outras é o próprio assunto */
    public Long colecao() {
        return ERA_COMPLETA.equals(type) ? franchiseTmdbId : personTmdbId;
    }

    /** "CHAPTER" no capítulo de um universo, "RETIRED" na era arquivada e nulo nas outras (no DTO e na exportação) */
    public String level() {
        if (retiredAt != null) return "RETIRED";
        return chapterOf != null ? "CHAPTER" : null;
    }

    /** conquista de maior fã de outra conta do Nitrate (nome e foto copiados na hora) */
    public UserAchievement(User user, String type, User alvo) {
        this(user, type, alvo.getId(), alvo.getName(), null, 0);
        this.subjectUsername = alvo.getUsername();
        this.subjectAvatar = alvo.getAvatarPath();
    }

    public Long getId() { return id; }
    public User getUser() { return user; }
    public String getType() { return type; }
    public Long getPersonTmdbId() { return personTmdbId; }
    public String getPersonName() { return personName; }
    public String getPersonProfilePath() { return personProfilePath; }
    public String getSubjectUsername() { return subjectUsername; }
    public String getSubjectAvatar() { return subjectAvatar; }
    public int getFilms() { return films; }
    public Long getFranchiseTmdbId() { return franchiseTmdbId; }
    public Long getChapterOf() { return chapterOf; }
    public void setChapterOf(Long chapterOf) { this.chapterOf = chapterOf; }
    public Instant getRetiredAt() { return retiredAt; }
    public boolean isHidden() { return hidden; }
    public void setHidden(boolean hidden) { this.hidden = hidden; }
    public Instant getAchievedAt() { return achievedAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof UserAchievement)) return false;
        return Objects.equals(id, ((UserAchievement) o).id);
    }

    @Override
    public int hashCode() { return Objects.hash(id); }
}

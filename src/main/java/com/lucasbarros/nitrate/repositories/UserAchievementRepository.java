package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserAchievement;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface UserAchievementRepository extends JpaRepository<UserAchievement, Long> {

    // nomes em português (NomesEmPortuguesBackfillService): o nome guardado nas conquistas de pessoa. Linhas: [Long tmdbId, String nome]
    @Query("select distinct a.personTmdbId, a.personName from UserAchievement a where a.personTmdbId is not null and a.type in :tipos")
    List<Object[]> findNomesDePessoas(@Param("tipos") Collection<String> tipos);

    @Modifying
    @Transactional
    @Query("update UserAchievement a set a.personName = :nome where a.personTmdbId = :tmdbId and a.type in :tipos")
    int renomearPessoa(@Param("tmdbId") Long tmdbId, @Param("nome") String nome, @Param("tipos") Collection<String> tipos);

    List<UserAchievement> findByUserOrderByAchievedAtDesc(User user);
    List<UserAchievement> findByUserAndHiddenFalseOrderByAchievedAtDesc(User user);
    // painel de admin: as mais recentes, já com a conta (sem uma consulta por conquista)
    @EntityGraph(attributePaths = "user")
    List<UserAchievement> findAllByOrderByAchievedAtDescIdDesc(Pageable pageable);
    Optional<UserAchievement> findByUserAndTypeAndPersonTmdbId(User user, String type, Long personTmdbId);

    // raridade das relíquias: quantas contas têm cada uma. Linhas: [String type, Long personTmdbId, Long contas]
    @Query("select a.type, a.personTmdbId, count(a) from UserAchievement a " +
            "where a.type in :types and a.personTmdbId in :ids group by a.type, a.personTmdbId")
    List<Object[]> contarPorAssunto(@Param("types") Collection<String> types, @Param("ids") Collection<Long> ids);

    @Modifying
    @Query("delete from UserAchievement a where a.user = :user")
    void deleteAllByUser(@Param("user") User user);

    // conquistas de maior fã que têm uma conta do Nitrate como assunto (o id dela fica em personTmdbId)
    @Modifying
    @Query("delete from UserAchievement a where a.subjectUsername is not null and a.personTmdbId = :userId")
    void deleteAllComAssunto(@Param("userId") Long userId);

    @Modifying
    @Query("update UserAchievement a set a.subjectUsername = :username, a.subjectAvatar = :avatar " +
            "where a.subjectUsername is not null and a.personTmdbId = :userId")
    void atualizarAssunto(@Param("userId") Long userId, @Param("username") String username, @Param("avatar") String avatar);
}

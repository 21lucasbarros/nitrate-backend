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

import java.time.Instant;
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
    // a era de um ator numa franquia (o mesmo ator pode ter era em mais de uma)
    Optional<UserAchievement> findByUserAndTypeAndPersonTmdbIdAndFranchiseTmdbId(User user, String type, Long personTmdbId, Long franchiseTmdbId);

    // reclassificação (ver AchievementService.reclassificar): as de franquia e de era de todas as contas
    List<UserAchievement> findByTypeIn(Collection<String> types);

    // só o nível: a data, o aviso e o resto da conquista ficam como estão
    @Modifying
    @Query("update UserAchievement a set a.chapterOf = :capitulo, a.retiredAt = :arquivada where a.id = :id")
    int reclassificar(@Param("id") Long id, @Param("capitulo") Long capitulo, @Param("arquivada") Instant arquivada);

    // raridade das relíquias: quantas contas têm cada uma (os capítulos e as eras arquivadas não contam).
    // Linhas: [String type, Long personTmdbId, Long contas]
    @Query("select a.type, a.personTmdbId, count(a) from UserAchievement a " +
            "where a.type in :types and a.personTmdbId in :ids and a.chapterOf is null and a.retiredAt is null " +
            "group by a.type, a.personTmdbId")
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

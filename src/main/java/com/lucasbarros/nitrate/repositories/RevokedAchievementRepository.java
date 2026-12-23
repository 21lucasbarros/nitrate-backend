package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.RevokedAchievement;
import com.lucasbarros.nitrate.entities.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RevokedAchievementRepository extends JpaRepository<RevokedAchievement, Long> {
    boolean existsByUserAndTypeAndPersonTmdbId(User user, String type, Long personTmdbId);

    // a revogação exata (a era vai com a franquia; franchiseTmdbId nulo vira "is null")
    boolean existsByUserAndTypeAndPersonTmdbIdAndFranchiseTmdbId(User user, String type, Long personTmdbId, Long franchiseTmdbId);

    // a era de um ator numa franquia está bloqueada: revogada nessa franquia ou antes da V21 (sem franquia, vale para todas)
    @Query("select count(r) > 0 from RevokedAchievement r where r.user = :user and r.type = :type and r.personTmdbId = :ator " +
            "and (r.franchiseTmdbId is null or r.franchiseTmdbId = :franquia)")
    boolean eraBloqueada(@Param("user") User user, @Param("type") String type, @Param("ator") Long ator, @Param("franquia") Long franquia);

    // conceder à mão desfaz o bloqueio
    @Modifying
    @Query("delete from RevokedAchievement r where r.user = :user and r.type = :type and r.personTmdbId = :personTmdbId")
    void desbloquear(@Param("user") User user, @Param("type") String type, @Param("personTmdbId") Long personTmdbId);

    @Modifying
    @Query("delete from RevokedAchievement r where r.user = :user")
    void deleteAllByUser(@Param("user") User user);
}

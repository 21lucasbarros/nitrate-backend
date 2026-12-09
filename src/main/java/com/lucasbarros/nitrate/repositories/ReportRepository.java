package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.Report;
import com.lucasbarros.nitrate.entities.User;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ReportRepository extends JpaRepository<Report, Long> {
    List<Report> findByStatusOrderByCreatedAtDescIdDesc(Report.Status status, Pageable pageable);
    List<Report> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);
    long countByStatus(Report.Status status);

    // denunciar de novo o que a pessoa já denunciou (e ainda espera o admin) não duplica
    @Query("select count(r) > 0 from Report r where r.reporter = :reporter and r.targetType = :type " +
            "and r.targetId = :targetId " +
            "and r.status = com.lucasbarros.nitrate.entities.Report.Status.OPEN")
    boolean existeAberta(@Param("reporter") User reporter, @Param("type") Report.TargetType type,
                         @Param("targetId") Long targetId);

    // as denúncias abertas do mesmo conteúdo (de várias pessoas) são resolvidas juntas
    @Query("select r from Report r where r.targetType = :type and r.targetId = :targetId " +
            "and r.status = com.lucasbarros.nitrate.entities.Report.Status.OPEN")
    List<Report> findAbertasDoMesmoAlvo(@Param("type") Report.TargetType type, @Param("targetId") Long targetId);

    // exclusão de conta: as denúncias que a pessoa fez e as que recebeu
    @Modifying
    @Query("delete from Report r where r.reporter = :user or r.reportedUser = :user")
    void deleteAllInvolving(@Param("user") User user);
}

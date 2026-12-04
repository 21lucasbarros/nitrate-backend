package com.lucasbarros.nitrate.repositories;

import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import com.lucasbarros.nitrate.entities.SeriesReview;
import java.util.List;
import com.lucasbarros.nitrate.entities.SeriesReviewCollaboration;
import com.lucasbarros.nitrate.entities.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SeriesReviewCollaborationRepository extends JpaRepository<SeriesReviewCollaboration, Long> {

    // exclusão de conta: os registros das duas pessoas deixam de apontar para as colaborações dela...
    @Modifying
    @Query("update SeriesReview r set r.collaboration = null where r.collaboration in " +
            "(select c from SeriesReviewCollaboration c where c.author = :user or c.invitee = :user)")
    void desligarReviewsDe(@Param("user") User user);

    // ...e as colaborações somem (as notificações delas já foram junto com as da pessoa)
    @Modifying
    @Query("delete from SeriesReviewCollaboration c where c.author = :user or c.invitee = :user")
    void deleteAllInvolving(@Param("user") User user);

    // exportação dos dados (LGPD): convites que a pessoa mandou ou recebeu
    @Query("select c from SeriesReviewCollaboration c where c.author = :user or c.invitee = :user order by c.createdAt desc")
    List<SeriesReviewCollaboration> findAllInvolving(@Param("user") User user);

    // trava a linha da review (select ... for update) até o fim da transação: dois "assisti com"
    // simultâneos na mesma review esperam um pelo outro, e o teto de pessoas é contado depois
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from SeriesReview r where r.id = :id")
    Optional<SeriesReview> travarReview(@Param("id") Long id);

    // teto de pessoas por registro em conjunto, contado no banco (ver SeriesReviewCollaborationService)
    long countByAuthorReview(SeriesReview authorReview);
}

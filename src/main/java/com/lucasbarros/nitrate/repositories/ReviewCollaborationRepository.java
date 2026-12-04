package com.lucasbarros.nitrate.repositories;

import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import com.lucasbarros.nitrate.entities.Review;
import java.util.List;
import com.lucasbarros.nitrate.entities.ReviewCollaboration;
import com.lucasbarros.nitrate.entities.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReviewCollaborationRepository extends JpaRepository<ReviewCollaboration, Long> {

    // exclusão de conta: as reviews das duas pessoas deixam de apontar para as colaborações dela...
    @Modifying
    @Query("update Review r set r.collaboration = null where r.collaboration in " +
            "(select c from ReviewCollaboration c where c.author = :user or c.invitee = :user)")
    void desligarReviewsDe(@Param("user") User user);

    // ...e as colaborações somem (as notificações delas já foram junto com as da pessoa)
    @Modifying
    @Query("delete from ReviewCollaboration c where c.author = :user or c.invitee = :user")
    void deleteAllInvolving(@Param("user") User user);

    // exportação dos dados (LGPD): convites que a pessoa mandou ou recebeu
    @Query("select c from ReviewCollaboration c where c.author = :user or c.invitee = :user order by c.createdAt desc")
    List<ReviewCollaboration> findAllInvolving(@Param("user") User user);

    // trava a linha da review (select ... for update) até o fim da transação: dois "assisti com"
    // simultâneos na mesma review esperam um pelo outro, e o teto de pessoas é contado depois
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Review r where r.id = :id")
    Optional<Review> travarReview(@Param("id") Long id);

    // teto de pessoas por review em conjunto, contado no banco (ver ReviewCollaborationService)
    long countByAuthorReview(Review authorReview);
}

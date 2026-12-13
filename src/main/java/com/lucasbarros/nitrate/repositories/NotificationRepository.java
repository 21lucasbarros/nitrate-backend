package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.Notification;
import com.lucasbarros.nitrate.entities.ReviewCollaboration;
import com.lucasbarros.nitrate.entities.Series;
import com.lucasbarros.nitrate.entities.SeriesReviewCollaboration;
import com.lucasbarros.nitrate.entities.User;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface NotificationRepository extends JpaRepository<Notification, Long> {
    // o sino mostra e conta só as que a pessoa não dispensou
    List<Notification> findByUserAndDismissedAtIsNullOrderByCreatedAtDescIdDesc(User user, Pageable pageable);
    long countByUserAndReadAtIsNullAndDismissedAtIsNull(User user);
    boolean existsByUserAndMovieAndType(User user, Movie movie, Notification.Type type);
    boolean existsByUserAndSeriesAndType(User user, Series series, Notification.Type type);
    boolean existsByUserAndSeriesAndTypeAndSeasonNumber(User user, Series series, Notification.Type type, Integer seasonNumber);
    boolean existsByUserAndSeriesAndTypeAndSeasonNumberAndEpisodeNumber(User user, Series series, Notification.Type type,
                                                                        Integer seasonNumber, Integer episodeNumber);

    @Modifying
    @Query("update Notification n set n.readAt = :agora where n.user = :user and n.readAt is null")
    int marcarTodasComoLidas(@Param("user") User user, @Param("agora") Instant agora);

    // dispensar: só as da própria pessoa (ids de outra conta são ignorados)
    @Modifying
    @Query("update Notification n set n.dismissedAt = :agora where n.user = :user and n.id in :ids and n.dismissedAt is null")
    int dispensar(@Param("user") User user, @Param("ids") Collection<Long> ids, @Param("agora") Instant agora);

    @Modifying
    @Query("update Notification n set n.dismissedAt = :agora where n.user = :user and n.dismissedAt is null")
    int dispensarTodas(@Param("user") User user, @Param("agora") Instant agora);

    // o Desfazer do sino
    @Modifying
    @Query("update Notification n set n.dismissedAt = null where n.user = :user and n.id in :ids")
    int restaurar(@Param("user") User user, @Param("ids") Collection<Long> ids);

    // deixar de seguir apaga o aviso: seguir e desseguir várias vezes não enche o sino
    @Modifying
    @Query("delete from Notification n where n.user = :user and n.actor = :actor and n.type = :type")
    void deleteByUserAndActorAndType(@Param("user") User user, @Param("actor") User actor,
                                     @Param("type") Notification.Type type);

    // a review em conjunto foi desfeita: os convites e aceites dela somem do sino
    @Modifying
    @Query("delete from Notification n where n.collaboration = :collaboration")
    void deleteByCollaboration(@Param("collaboration") ReviewCollaboration collaboration);

    // quem foi convidado respondeu: o convite não fica mais como novo no sino
    @Modifying
    @Query("update Notification n set n.readAt = :agora where n.collaboration = :collaboration " +
            "and n.type = :type and n.readAt is null")
    void marcarComoLidas(@Param("collaboration") ReviewCollaboration collaboration,
                         @Param("type") Notification.Type type, @Param("agora") Instant agora);

    // o mesmo para os registros de série em conjunto
    @Modifying
    @Query("delete from Notification n where n.seriesCollaboration = :collaboration")
    void deleteBySeriesCollaboration(@Param("collaboration") SeriesReviewCollaboration collaboration);

    @Modifying
    @Query("update Notification n set n.readAt = :agora where n.seriesCollaboration = :collaboration " +
            "and n.type = :type and n.readAt is null")
    void marcarComoLidas(@Param("collaboration") SeriesReviewCollaboration collaboration,
                         @Param("type") Notification.Type type, @Param("agora") Instant agora);

    // exclusão de conta: os avisos da pessoa e os que ela gerou para outros
    @Modifying
    @Query("delete from Notification n where n.user = :user or n.actor = :user")
    void deleteAllByUser(@Param("user") User user);
}

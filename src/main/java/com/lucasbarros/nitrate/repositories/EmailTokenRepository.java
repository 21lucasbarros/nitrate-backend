package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.EmailToken;
import com.lucasbarros.nitrate.entities.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface EmailTokenRepository extends JpaRepository<EmailToken, Long> {
    Optional<EmailToken> findByTokenHash(String tokenHash);

    // a troca de e-mail pendente mais recente (o "aguardando confirmação" das configurações)
    Optional<EmailToken> findFirstByUserAndPurposeAndExpiresAtAfterOrderByCreatedAtDesc(
            User user, EmailToken.Purpose purpose, Instant agora);

    @Modifying
    @Query("delete from EmailToken t where t.user = :user and t.purpose = :purpose")
    void deleteAllByUserAndPurpose(@Param("user") User user, @Param("purpose") EmailToken.Purpose purpose);

    @Modifying
    @Query("delete from EmailToken t where t.user = :user")
    void deleteAllByUser(@Param("user") User user);

    @Modifying
    @Query("delete from EmailToken t where t.expiresAt < :agora")
    void deleteAllExpiredBefore(@Param("agora") Instant agora);
}

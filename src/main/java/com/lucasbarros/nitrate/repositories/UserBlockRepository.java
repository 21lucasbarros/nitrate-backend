package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserBlock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface UserBlockRepository extends JpaRepository<UserBlock, Long> {
    Optional<UserBlock> findByBlockerAndBlocked(User blocker, User blocked);
    boolean existsByBlockerAndBlocked(User blocker, User blocked);
    List<UserBlock> findByBlockerOrderByCreatedAtDesc(User blocker);

    // um dos dois bloqueou o outro
    @Query("select count(b) > 0 from UserBlock b where (b.blocker = :a and b.blocked = :b) " +
            "or (b.blocker = :b and b.blocked = :a)")
    boolean existsEntre(@Param("a") User a, @Param("b") User b);

    // quem a pessoa bloqueou e quem bloqueou ela: o conteúdo deles some para ela
    @Query("select lower(b.blocked.username) from UserBlock b where b.blocker = :user")
    List<String> usernamesBloqueadosPor(@Param("user") User user);

    @Query("select lower(b.blocker.username) from UserBlock b where b.blocked = :user")
    List<String> usernamesQueBloquearam(@Param("user") User user);

    // exclusão de conta
    @Modifying
    @Query("delete from UserBlock b where b.blocker = :user or b.blocked = :user")
    void deleteAllInvolving(@Param("user") User user);
}

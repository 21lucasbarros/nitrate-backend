package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserMoviePoster;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface UserMoviePosterRepository extends JpaRepository<UserMoviePoster, Long> {
    Optional<UserMoviePoster> findByUserAndMovie(User user, Movie movie);
    List<UserMoviePoster> findByUser(User user);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserMoviePoster p where p.user = :user")
    void deleteAllByUser(@Param("user") User user);
}

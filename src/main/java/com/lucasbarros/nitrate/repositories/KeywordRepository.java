package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.Keyword;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface KeywordRepository extends JpaRepository<Keyword, Long> {
    Optional<Keyword> findByTmdbId(Long tmdbId);
    List<Keyword> findByTmdbIdIn(Collection<Long> tmdbIds);

    @Modifying
    @Query(value = "INSERT INTO tb_keyword (tmdb_id, name) VALUES (:tmdbId, :name) ON CONFLICT (tmdb_id) DO NOTHING", nativeQuery = true)
    void inserirSeAusente(@Param("tmdbId") Long tmdbId, @Param("name") String name);
}

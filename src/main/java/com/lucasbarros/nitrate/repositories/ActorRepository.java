package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.Actor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface ActorRepository extends JpaRepository<Actor, Long> {
    Optional<Actor> findByName(String name);

    // nomes em português (NomesEmPortuguesBackfillService). Linhas: [Long id, String name]
    @Query("select a.id, a.name from Actor a")
    List<Object[]> findNomes();
}

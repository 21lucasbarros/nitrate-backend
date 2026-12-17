package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.FavoritePerson;
import com.lucasbarros.nitrate.entities.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface FavoritePersonRepository extends JpaRepository<FavoritePerson, Long> {

    // nomes em português (NomesEmPortuguesBackfillService). Linhas: [Long tmdbId, String nome]
    @Query("select distinct a.tmdbId, a.name from FavoritePerson a")
    List<Object[]> findNomes();

    @Modifying
    @Transactional
    @Query("update FavoritePerson a set a.name = :nome where a.tmdbId = :tmdbId")
    int renomear(@Param("tmdbId") Long tmdbId, @Param("nome") String nome);

    List<FavoritePerson> findByUserOrderByPositionAsc(User user);

    // projeção enxuta para o recomendador: evita recarregar a entidade User EAGER fora de transação
    @Query("select f.kind, f.tmdbId, f.name, f.position from FavoritePerson f where f.user = :user order by f.position asc")
    List<Object[]> findSinaisParaRecomendacao(@Param("user") User user);

    List<FavoritePerson> findByUserAndKindOrderByPositionAsc(User user, FavoritePerson.Kind kind);

    // mesmo motivo do FavoriteFilmRepository: apaga direto no banco antes de inserir a lista nova
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from FavoritePerson f where f.user = :user and f.kind = :kind")
    void deleteAllByUserAndKind(@Param("user") User user, @Param("kind") FavoritePerson.Kind kind);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from FavoritePerson f where f.user = :user")
    void deleteAllByUser(@Param("user") User user);
}

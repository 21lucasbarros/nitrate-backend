package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.Genre;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface GenreRepository extends JpaRepository<Genre, Long> {
    Optional<Genre> findByName(String name);

    /**
     * Gêneros da busca pelo nome, como as franquias (V7), juntando os de filmes (tb_genre) e os de
     * séries (tb_series_genre): o mesmo nome nos dois vira uma linha só. Fora os que nenhum título tem.
     * Linhas: [String nome, Number filmes, Number séries]
     */
    @Query(value = """
            select nome, sum(filmes) as filmes, sum(series) as series from (
                select g.name as nome, count(mg.movie_id) as filmes, 0 as series
                from tb_genre g left join tb_movie_genre mg on mg.genre_id = g.id
                where busca_normalizar(g.name) like '%' || busca_normalizar(:termo) || '%'
                   or word_similarity(busca_normalizar(:termo), busca_normalizar(g.name)) >= 0.5
                group by g.name
                union all
                select sg.genre, 0, count(distinct sg.series_id)
                from tb_series_genre sg
                where busca_normalizar(sg.genre) like '%' || busca_normalizar(:termo) || '%'
                   or word_similarity(busca_normalizar(:termo), busca_normalizar(sg.genre)) >= 0.5
                group by sg.genre
            ) g
            group by nome
            having sum(filmes) + sum(series) > 0
            order by word_similarity(busca_normalizar(:termo), busca_normalizar(nome)) desc, nome
            limit :limite""", nativeQuery = true)
    List<Object[]> buscarPorNome(@Param("termo") String termo, @Param("limite") int limite);
}

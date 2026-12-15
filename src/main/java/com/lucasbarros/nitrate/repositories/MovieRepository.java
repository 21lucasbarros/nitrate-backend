package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.Movie;
import jakarta.persistence.QueryHint;
import org.hibernate.jpa.HibernateHints;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

public interface MovieRepository extends JpaRepository<Movie, Long> {

    // nomes em português (NomesEmPortuguesBackfillService). Linhas: [Long id, Long tmdbId, String title, String diretor]
    @Query("select m.id, m.tmdbId, m.title, d.name from Movie m left join m.director d where m.tmdbId is not null")
    List<Object[]> findTitulosEDiretores();

    // os filmes com alguém destes atores no elenco. Linhas: [Long id, Long tmdbId]
    @Query("select distinct mc.movie.id, mc.movie.tmdbId from MovieCast mc where mc.actor.id in :atores and mc.movie.tmdbId is not null")
    List<Object[]> findComAtores(@Param("atores") Collection<Long> atores);
    Optional<Movie> findByTmdbId(Long tmdbId);
    boolean existsByTmdbId(Long tmdbId);
    Optional<Movie> findBySlug(String slug);
    boolean existsBySlug(String slug);
    List<Movie> findBySlugIsNull();

    // filtro do catálogo: só os gêneros que algum filme tem
    @Query("select distinct g.name from Movie m join m.genres g")
    List<String> findNomesDeGeneros();

    @Query("select m.slug from Movie m where m.slug is not null")
    List<String> findAllSlugs();
    List<Movie> findByTmdbIdIn(Collection<Long> tmdbIds);

    // busca global (V7): os filmes do catálogo cujo título contém o termo ou se parece com ele, sem
    // acento nem caixa, pelo título traduzido ou por qualquer outro (original, outras línguas: V11).
    // Completa a busca do TMDB (e a substitui se ele estiver fora). Cada lado do union usa o próprio
    // índice de trigramas; o filme fica com a semelhança do título que mais bateu
    @Query(value = """
            with candidatos as (
                select m.id, word_similarity(busca_normalizar(:termo), busca_normalizar(m.title)) as semelhanca
                from tb_movie m
                where m.tmdb_id is not null
                  and (busca_normalizar(m.title) like '%' || busca_normalizar(:termo) || '%'
                       or busca_normalizar(:termo) <% busca_normalizar(m.title))
                union all
                select m.id, word_similarity(busca_normalizar(:termo), busca_normalizar(t.titulo))
                from tb_titulo_alternativo t
                join tb_movie m on m.tmdb_id = t.tmdb_id
                where t.tipo = 'FILME'
                  and (busca_normalizar(t.titulo) like '%' || busca_normalizar(:termo) || '%'
                       or busca_normalizar(:termo) <% busca_normalizar(t.titulo))
            )
            select m.* from tb_movie m
            join (select id, max(semelhanca) as semelhanca from candidatos group by id) c on c.id = m.id
            order by c.semelhanca desc, length(m.title), m.id
            limit :limite""", nativeQuery = true)
    List<Movie> buscarPorTitulo(@Param("termo") String termo, @Param("limite") int limite);

    // um filme qualquer da franquia: pelos detalhes dele no TMDB se descobre a coleção
    Optional<Movie> findFirstByFranchiseAndTmdbIdIsNotNull(com.lucasbarros.nitrate.entities.Franchise franchise);

    // o grafo carrega o acervo em três consultas só com as colunas que usa: buscar as entidades
    // com join fetch repetia a linha inteira do filme (com o overview) a cada gênero e a cada
    // membro do elenco, dezenas de MB por montagem.
    // Em Stream, lidas do banco aos poucos (FETCH_GRAFO linhas por vez): numa List o resultado
    // inteiro ficava na memória antes de virar grafo (o elenco, 1,6 milhão de linhas, ocupava
    // ~290 MB além do grafo em uso) e estourava o heap. Precisam de transação aberta e de fechar.
    String FETCH_GRAFO = "5000";

    @QueryHints(@QueryHint(name = HibernateHints.HINT_FETCH_SIZE, value = FETCH_GRAFO))
    @Query("select m.id, m.title, m.releaseYear, m.rating, m.tmdbId, m.slug, m.posterPath, m.releaseDate, " +
            "d.id, d.name, f.id, f.name from Movie m left join m.director d left join m.franchise f")
    Stream<Object[]> streamResumosParaGrafo();

    @QueryHints(@QueryHint(name = HibernateHints.HINT_FETCH_SIZE, value = FETCH_GRAFO))
    @Query("select m.id, g.id, g.name from Movie m join m.genres g")
    Stream<Object[]> streamGenerosParaGrafo();

    @QueryHints(@QueryHint(name = HibernateHints.HINT_FETCH_SIZE, value = FETCH_GRAFO))
    @Query("select c.movie.id, a.id, a.name, c.role from MovieCast c join c.actor a")
    Stream<Object[]> streamElencoParaGrafo();

    @Modifying
    @Transactional
    @Query("update Movie m set m.grafoExpandido = true where m.id = :id")
    void marcarGrafoExpandido(@Param("id") Long id);

    // filmes importados antes de a data de estreia existir. Linhas: [Long id, Long tmdbId]
    @Query("select m.id, m.tmdbId from Movie m where m.releaseDate is null and m.tmdbId is not null order by m.id")
    List<Object[]> findSemDataDeEstreia();

    // os mesmos, mas só os que estão no diário de alguém (é neles que a ordem por lançamento aparece)
    @Query("select distinct r.movie.id, r.movie.tmdbId from Review r " +
            "where r.movie.releaseDate is null and r.movie.tmdbId is not null")
    List<Object[]> findSemDataDeEstreiaEmDiarios();

    @Modifying
    @Transactional
    @Query("update Movie m set m.releaseDate = :estreia where m.id = :id")
    void atualizarDataDeEstreia(@Param("id") Long id, @Param("estreia") LocalDate estreia);

    // Radar de Estreias: grava só o que a verificação encontrou, sem regravar o filme inteiro
    @Modifying
    @Transactional
    @Query("update Movie m set m.releaseDate = :estreia, m.radarNosCinemas = :nosCinemas, " +
            "m.radarNoStreaming = :noStreaming where m.id = :id")
    void atualizarRadar(@Param("id") Long id, @Param("estreia") LocalDate estreia,
                        @Param("nosCinemas") boolean nosCinemas, @Param("noStreaming") boolean noStreaming);
}

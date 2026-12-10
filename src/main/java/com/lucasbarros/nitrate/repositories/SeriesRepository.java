package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.Series;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface SeriesRepository extends JpaRepository<Series, Long> {

    // nomes em português (NomesEmPortuguesBackfillService). Linhas: [Long id, Long tmdbId, String name, String creators]
    @Query("select s.id, s.tmdbId, s.name, s.creators from Series s where s.tmdbId is not null")
    List<Object[]> findNomesECriadores();
    Optional<Series> findByTmdbId(Long tmdbId);
    Optional<Series> findBySlug(String slug);
    boolean existsBySlug(String slug);
    List<Series> findByTmdbIdIn(Collection<Long> tmdbIds);

    // busca global (V7 e V11), como MovieRepository.buscarPorTitulo: pelo nome traduzido ou por qualquer outro
    @Query(value = """
            with candidatos as (
                select s.id, word_similarity(busca_normalizar(:termo), busca_normalizar(s.name)) as semelhanca
                from tb_series s
                where busca_normalizar(s.name) like '%' || busca_normalizar(:termo) || '%'
                   or busca_normalizar(:termo) <% busca_normalizar(s.name)
                union all
                select s.id, word_similarity(busca_normalizar(:termo), busca_normalizar(t.titulo))
                from tb_titulo_alternativo t
                join tb_series s on s.tmdb_id = t.tmdb_id
                where t.tipo = 'SERIE'
                  and (busca_normalizar(t.titulo) like '%' || busca_normalizar(:termo) || '%'
                       or busca_normalizar(:termo) <% busca_normalizar(t.titulo))
            )
            select s.* from tb_series s
            join (select id, max(semelhanca) as semelhanca from candidatos group by id) c on c.id = s.id
            order by c.semelhanca desc, length(s.name), s.id
            limit :limite""", nativeQuery = true)
    List<Series> buscarPorNome(@Param("termo") String termo, @Param("limite") int limite);

    // filtro do catálogo: só os gêneros que alguma série tem
    @Query("select distinct g from Series s join s.genres g")
    List<String> findNomesDeGeneros();

    // Radar de Estreias: séries que alguém tem na watchlist ou já registrou e que ainda podem ter
    // novidade: não estrearam (ou nunca foram verificadas e podem ter estreado há pouco) ou
    // seguem no ar e podem ganhar temporada nova. As verificadas há mais tempo vêm primeiro
    @Query("select s.id from Series s " +
            "where (exists (select 1 from SeriesWatchlistItem w where w.series = s) " +
            "    or exists (select 1 from SeriesReview r where r.series = s)) " +
            "and (((s.radarEstreou is null or s.radarEstreou = false) " +
            "      and (s.firstAirDate is null or s.firstAirDate >= :desde)) " +
            "  or (s.radarEstreou = true and s.lastAirYear is null)) " +
            "order by s.radarVerificadoEm asc nulls first, s.id")
    List<Long> findIdsParaRadar(@Param("desde") LocalDate desde);

    // Radar de Estreias: grava só o que a verificação encontrou, sem regravar a série inteira
    @Modifying
    @Transactional
    @Query("update Series s set s.firstAirDate = :estreia, s.radarEstreou = :estreou, " +
            "s.radarUltimaTemporada = :ultimaTemporada, s.radarUltimoEpisodioTemporada = :episodioTemporada, " +
            "s.radarUltimoEpisodio = :episodio, s.status = :status, s.lastAirYear = :lastAirYear, " +
            "s.radarVerificadoEm = :agora where s.id = :id")
    void atualizarRadar(@Param("id") Long id, @Param("estreia") LocalDate estreia, @Param("estreou") boolean estreou,
                        @Param("ultimaTemporada") Integer ultimaTemporada,
                        @Param("episodioTemporada") Integer episodioTemporada, @Param("episodio") Integer episodio,
                        @Param("status") String status,
                        @Param("lastAirYear") Integer lastAirYear, @Param("agora") Instant agora);
}

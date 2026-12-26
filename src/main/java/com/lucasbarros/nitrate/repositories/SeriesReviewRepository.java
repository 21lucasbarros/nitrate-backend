package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.Series;
import com.lucasbarros.nitrate.entities.SeriesReview;
import com.lucasbarros.nitrate.entities.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

public interface SeriesReviewRepository extends JpaRepository<SeriesReview, Long> {

    // descoberta pela comunidade, como nos filmes: as séries que mais gente registrou desde `desde`.
    // Linhas: [Long seriesId, Long pessoas]
    @Query("select r.series.id, count(distinct r.user) from SeriesReview r " +
            "where r.createdAt >= :desde group by r.series.id order by count(distinct r.user) desc, r.series.id desc")
    List<Object[]> findMaisRegistradas(@Param("desde") Instant desde, Pageable pageable);

    List<SeriesReview> findBySeriesOrderByCreatedAtDesc(Series series);
    // registros públicos da série: só os mais recentes
    List<SeriesReview> findBySeriesOrderByCreatedAtDesc(Series series, Pageable pageable);
    List<SeriesReview> findByUserOrderByCreatedAtDesc(User user);
    List<SeriesReview> findByUserAndSeriesOrderByWatchedOnDescCreatedAtDesc(User user, Series series);
    List<SeriesReview> findByUserAndWatchedOnBetweenOrderByWatchedOnAsc(User user, LocalDate inicio, LocalDate fim);
    List<SeriesReview> findAllByOrderByCreatedAtDesc(Pageable pageable);
    // diário do perfil, junto com os filmes
    Page<SeriesReview> findByUser(User user, Pageable pageable);
    Page<SeriesReview> findByUserAndTextIsNotNull(User user, Pageable pageable);
    long countByUser(User user);
    long countByUserAndTextIsNotNull(User user);
    // diário filtrado por ano: o que foi assistido entre as duas datas, inclusive
    Page<SeriesReview> findByUserAndWatchedOnBetween(User user, LocalDate de, LocalDate ate, Pageable pageable);
    Page<SeriesReview> findByUserAndTextIsNotNullAndWatchedOnBetween(User user, LocalDate de, LocalDate ate, Pageable pageable);
    long countByUserAndWatchedOnBetween(User user, LocalDate de, LocalDate ate);
    long countByUserAndTextIsNotNullAndWatchedOnBetween(User user, LocalDate de, LocalDate ate);
    // quantas séries diferentes a pessoa registrou (a aba Séries do perfil)
    @Query("select count(distinct r.series) from SeriesReview r where r.user = :user")
    long countSeriesDistintas(@Param("user") User user);
    // feed: o que as pessoas que `user` segue registraram por último, como o dos filmes (até `porPessoa` de cada,
    // sem as sessões antigas registradas depois)
    @Query(value = "select * from tb_series_review where id in (select id from (" +
            "select id, row_number() over (partition by user_id order by created_at desc, id desc) as posicao from tb_series_review " +
            "where user_id in (select f.followed_id from tb_follow f where f.follower_id = :userId) " +
            "and (watched_on is null or watched_on >= cast(created_at as date) - 3)) t " +
            "where t.posicao <= :porPessoa) " +
            "order by created_at desc, id desc limit :limite", nativeQuery = true)
    List<SeriesReview> findFeed(@Param("userId") Long userId, @Param("porPessoa") int porPessoa, @Param("limite") int limite);

    // Radar de Estreias: quem já registrou a série (ou uma temporada dela) e vai querer saber da próxima
    // nota média da série inteira (sem as de temporada e episódio), como a dos filmes na página da pessoa.
    // Linhas: [Long tmdbId, Double media, Long pessoas]
    @Query("select r.series.tmdbId, avg(r.rating), count(distinct r.user) from SeriesReview r " +
            "where r.rating is not null and r.seasonNumber is null and r.series.tmdbId in :tmdbIds group by r.series.tmdbId")
    List<Object[]> findMediasPorTmdbId(@Param("tmdbIds") Collection<Long> tmdbIds);

    // quais destas séries (ids do TMDB) a pessoa já registrou, inteira, temporada ou episódio: página de alguém do elenco
    @Query("select distinct r.series.tmdbId from SeriesReview r where r.user = :user and r.series.tmdbId in :tmdbIds")
    List<Long> findTmdbIdsAssistidos(@Param("user") User user, @Param("tmdbIds") Collection<Long> tmdbIds);

    @Query("select distinct r.user from SeriesReview r where r.series = :series")
    List<User> findUsuariosQueRegistraram(@Param("series") Series series);

    // Radar de Estreias, episódio novo: quem acompanha a série episódio por episódio e até onde chegou.
    // Linhas: [User user, Integer temporada, Integer episodio], uma por registro de episódio
    @Query("select r.user, r.seasonNumber, r.episodeNumber from SeriesReview r " +
            "where r.series = :series and r.seasonNumber is not null and r.episodeNumber is not null")
    List<Object[]> findEpisodiosRegistrados(@Param("series") Series series);

    @Query("select r.watchedOn from SeriesReview r where r.user = :user and r.watchedOn is not null")
    List<LocalDate> findDatasAssistidas(@Param("user") User user);

    @Modifying
    @Query("delete from SeriesReview r where r.user = :user")
    void deleteAllByUser(@Param("user") User user);
}

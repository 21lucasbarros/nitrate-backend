package com.lucasbarros.nitrate.recommender.hybrid;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.lucasbarros.nitrate.entities.RoleType;
import com.lucasbarros.nitrate.recommender.hybrid.CandidatePool.AnchorHit;
import com.lucasbarros.nitrate.recommender.hybrid.CandidatePool.SocialHit;
import com.lucasbarros.nitrate.recommender.hybrid.MovieFeatures.CastFeature;
import com.lucasbarros.nitrate.recommender.hybrid.MovieFeatures.IdName;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile.Anchor;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile.EntityStats;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile.FranchiseAffinity;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile.MovieInteraction;
import com.lucasbarros.nitrate.taste.TasteQuiz;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Estágio 1 em produção: recuperação multi-canal diretamente sobre PostgreSQL indexado
 * + cache Caffeine limitado de MovieFeatures (15.000 filmes quentes, ~52 MB retidos no heap).
 *
 * Nunca carrega o catálogo inteiro na JVM e nunca faz full-scan de gêneros comuns como "Drama".
 * Funciona tanto com tb_movie_similarity pré-computada quanto no Dia 1 (fallback indexado ao vivo).
 */
@Component
public class PostgresCandidateSource implements CandidateSource {

    private static final Logger log = LoggerFactory.getLogger(PostgresCandidateSource.class);
    private static final ZoneId FUSO_BR = ZoneId.of("America/Sao_Paulo");

    public static final short CHANNEL_CONTENT = 1;
    public static final short CHANNEL_CF = 2;

    private static final double RARE_GENRE_FRACTION = 0.05;
    private static final double MIN_GENRE_IDF = 0.20;
    private static final Duration STATS_TTL = Duration.ofHours(2);

    private final NamedParameterJdbcTemplate jdbc;

    // Cache compacto e limitado dos filmes mais acessados (~15k filmes ≈ ~52 MB retidos no heap; seguro em container de 1 GB)
    private final Cache<Long, MovieFeatures> movieCache = Caffeine.newBuilder()
            .maximumSize(15_000)
            .expireAfterWrite(Duration.ofHours(6))
            .build();

    // Métrica de tráfego: quantas features saíram do cache e quantas foram lidas do banco (desde o boot)
    private final AtomicLong featuresDoCache = new AtomicLong();
    private final AtomicLong featuresDoBanco = new AtomicLong();

    private volatile Map<String, Double> cachedGenreIdf = Map.of();
    private volatile Instant genreIdfLoadedAt = Instant.EPOCH;
    private volatile int cachedActiveUsers = 0;
    private volatile Instant activeUsersLoadedAt = Instant.EPOCH;

    public PostgresCandidateSource(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void evictMovie(Long movieId) {
        if (movieId != null) movieCache.invalidate(movieId);
    }

    public void evictAllMovies() {
        movieCache.invalidateAll();
    }

    /** Contagem acumulada desde o boot; quem mede uma etapa compara duas leituras. */
    public record ContagemDeFeatures(long doCache, long doBanco) {
        public ContagemDeFeatures desde(ContagemDeFeatures antes) {
            return new ContagemDeFeatures(doCache - antes.doCache, doBanco - antes.doBanco);
        }
    }

    public ContagemDeFeatures contagemDeFeatures() {
        return new ContagemDeFeatures(featuresDoCache.get(), featuresDoBanco.get());
    }

    @Override
    public Map<String, Double> genreIdf() {
        if (!cachedGenreIdf.isEmpty() && genreIdfLoadedAt.plus(STATS_TTL).isAfter(Instant.now())) {
            return cachedGenreIdf;
        }
        try {
            Long totalMovies = jdbc.getJdbcTemplate().queryForObject("SELECT GREATEST(count(*), 1) FROM tb_movie", Long.class);
            long total = totalMovies == null ? 1L : totalMovies;
            Map<String, Double> map = new HashMap<>();
            jdbc.getJdbcTemplate().query("""
                    SELECT g.name, count(mg.movie_id) AS cnt
                    FROM tb_genre g
                    JOIN tb_movie_genre mg ON mg.genre_id = g.id
                    GROUP BY g.id, g.name
                    """, rs -> {
                String name = rs.getString("name");
                long cnt = rs.getLong("cnt");
                if (name != null && cnt > 0) {
                    double frac = (double) cnt / total;
                    double idf = Math.log(1.0 / frac) / Math.log(1.0 / RARE_GENRE_FRACTION);
                    map.put(MovieFeatures.normalize(name), Math.max(MIN_GENRE_IDF, Math.min(1.0, idf)));
                }
            });
            cachedGenreIdf = Map.copyOf(map);
            genreIdfLoadedAt = Instant.now();
        } catch (RuntimeException e) {
            log.warn("Falha ao carregar IDF de gêneros: {}", e.getMessage());
        }
        return cachedGenreIdf;
    }

    public int totalActiveUsers() {
        if (activeUsersLoadedAt.plus(Duration.ofMinutes(30)).isAfter(Instant.now())) {
            return cachedActiveUsers;
        }
        try {
            Integer cnt = jdbc.getJdbcTemplate().queryForObject(
                    "SELECT count(DISTINCT user_id) FROM tb_review WHERE liked = true OR rating >= 3.5",
                    Integer.class);
            cachedActiveUsers = cnt == null ? 0 : cnt;
            activeUsersLoadedAt = Instant.now();
        } catch (RuntimeException e) {
            log.warn("Falha ao contar usuários ativos: {}", e.getMessage());
        }
        return cachedActiveUsers;
    }

    @Override
    public Map<Long, MovieFeatures> loadMovieFeatures(Collection<Long> movieIds) {
        if (movieIds == null || movieIds.isEmpty()) return Map.of();

        Map<Long, MovieFeatures> result = new HashMap<>(movieIds.size());
        List<Long> missing = new ArrayList<>();
        for (Long id : new LinkedHashSet<>(movieIds)) {
            if (id == null) continue;
            MovieFeatures cached = movieCache.getIfPresent(id);
            if (cached != null) result.put(id, cached);
            else missing.add(id);
        }
        featuresDoCache.addAndGet(result.size());
        featuresDoBanco.addAndGet(missing.size());
        if (missing.isEmpty()) return result;

        // Carrega em lotes de até 500 IDs para manter queries rápidas e planos de execução limpos
        for (int start = 0; start < missing.size(); start += 500) {
            List<Long> batch = missing.subList(start, Math.min(start + 500, missing.size()));
            Map<Long, MovieFeatures> loaded = loadBatchFromDb(batch);
            result.putAll(loaded);
            movieCache.putAll(loaded);
        }
        return result;
    }

    private Map<Long, MovieFeatures> loadBatchFromDb(List<Long> ids) {
        MapSqlParameterSource params = new MapSqlParameterSource("ids", ids);

        record BaseRow(Long id, Long tmdbId, String title, String slug, String posterPath,
                       Integer releaseYear, LocalDate releaseDate, Double rating, Integer voteCount,
                       Double popularity, String originalLanguage, Integer runtime, Double qualityPrior,
                       Long directorId, Long directorTmdbId, String directorName,
                       Long franchiseId, String franchiseName,
                       int nitrateLikes, Double nitrateAvgRating, int nitrateRatingCount) {}

        // Consulta 1/3: filme + diretor + franquia + estatísticas da comunidade Nitrate em um único round-trip
        Map<Long, BaseRow> bases = new LinkedHashMap<>();
        jdbc.query("""
                SELECT m.id, m.tmdb_id, m.title, m.slug, m.poster_path, m.release_year, m.release_date,
                       m.rating, m.vote_count, m.popularity, m.original_language, m.runtime, m.quality_prior,
                       d.id AS director_id, d.tmdb_id AS director_tmdb_id, d.name AS director_name,
                       f.id AS franchise_id, f.name AS franchise_name,
                       COALESCE(st.likes, 0) AS likes, st.avg_rating, COALESCE(st.rating_cnt, 0) AS rating_cnt
                FROM tb_movie m
                LEFT JOIN tb_director d ON d.id = m.director_id
                LEFT JOIN tb_franchise f ON f.id = m.franchise_id
                LEFT JOIN (
                    SELECT movie_id,
                           count(DISTINCT CASE WHEN liked = true OR rating >= 3.5 THEN user_id END) AS likes,
                           avg(rating) AS avg_rating,
                           count(rating) AS rating_cnt
                    FROM tb_review
                    WHERE movie_id IN (:ids)
                    GROUP BY movie_id
                ) st ON st.movie_id = m.id
                WHERE m.id IN (:ids)
                """, params, rs -> {
            long id = rs.getLong("id");
            Date rd = rs.getDate("release_date");
            bases.put(id, new BaseRow(
                    id,
                    (Long) rs.getObject("tmdb_id"),
                    rs.getString("title"),
                    rs.getString("slug"),
                    rs.getString("poster_path"),
                    (Integer) rs.getObject("release_year"),
                    rd == null ? null : rd.toLocalDate(),
                    (Double) rs.getObject("rating"),
                    (Integer) rs.getObject("vote_count"),
                    (Double) rs.getObject("popularity"),
                    rs.getString("original_language"),
                    (Integer) rs.getObject("runtime"),
                    (Double) rs.getObject("quality_prior"),
                    (Long) rs.getObject("director_id"),
                    (Long) rs.getObject("director_tmdb_id"),
                    rs.getString("director_name"),
                    (Long) rs.getObject("franchise_id"),
                    rs.getString("franchise_name"),
                    rs.getInt("likes"),
                    (Double) rs.getObject("avg_rating"),
                    rs.getInt("rating_cnt")
            ));
        });
        if (bases.isEmpty()) return Map.of();

        // Consulta 2/3: gêneros + keywords consolidados em um único round-trip (UNION ALL indexado)
        Map<Long, List<IdName>> genresByMovie = new HashMap<>();
        Map<Long, List<IdName>> keywordsByMovie = new HashMap<>();
        jdbc.query("""
                SELECT 'G' AS kind, mg.movie_id, g.id, g.name
                FROM tb_movie_genre mg
                JOIN tb_genre g ON g.id = mg.genre_id
                WHERE mg.movie_id IN (:ids)
                UNION ALL
                SELECT 'K' AS kind, mk.movie_id, k.id, k.name
                FROM tb_movie_keyword mk
                JOIN tb_keyword k ON k.id = mk.keyword_id
                WHERE mk.movie_id IN (:ids)
                """, params, rs -> {
            String kind = rs.getString("kind");
            long mid = rs.getLong("movie_id");
            IdName item = new IdName(rs.getLong("id"), rs.getString("name"));
            if ("G".equals(kind)) {
                genresByMovie.computeIfAbsent(mid, k -> new ArrayList<>()).add(item);
            } else {
                keywordsByMovie.computeIfAbsent(mid, k -> new ArrayList<>()).add(item);
            }
        });

        // Consulta 3/3: elenco indexado por movie_id
        Map<Long, List<CastFeature>> castByMovie = new HashMap<>();
        jdbc.query("""
                SELECT mc.movie_id, a.id AS actor_id, a.tmdb_id AS actor_tmdb_id, a.name, mc.role
                FROM tb_movie_cast mc
                JOIN tb_actor a ON a.id = mc.actor_id
                WHERE mc.movie_id IN (:ids)
                """, params, rs -> {
            String roleStr = rs.getString("role");
            RoleType role = roleStr == null ? RoleType.CAMEO : RoleType.valueOf(roleStr);
            castByMovie.computeIfAbsent(rs.getLong("movie_id"), k -> new ArrayList<>())
                    .add(new CastFeature(rs.getLong("actor_id"), (Long) rs.getObject("actor_tmdb_id"),
                            rs.getString("name"), role));
        });

        Map<Long, MovieFeatures> out = new HashMap<>(bases.size());
        for (BaseRow b : bases.values()) {
            out.put(b.id(), new MovieFeatures(
                    b.id(), b.tmdbId(), b.title(), b.slug(), b.posterPath(),
                    b.releaseYear(), b.releaseDate(), b.rating(), b.voteCount(), b.popularity(),
                    b.originalLanguage(), b.runtime(), b.qualityPrior(),
                    b.directorId(), b.directorTmdbId(), b.directorName(),
                    b.franchiseId(), b.franchiseName(),
                    List.copyOf(genresByMovie.getOrDefault(b.id(), List.of())),
                    List.copyOf(castByMovie.getOrDefault(b.id(), List.of())),
                    List.copyOf(keywordsByMovie.getOrDefault(b.id(), List.of())),
                    b.nitrateLikes(),
                    b.nitrateAvgRating(),
                    b.nitrateRatingCount()
            ));
        }
        return out;
    }

    @Override
    public CandidatePool retrieve(UserTasteProfile profile,
                                  Set<Long> excludedIds,
                                  Long ignoreUserId,
                                  int maxCandidates) {
        LocalDate hoje = LocalDate.now(FUSO_BR);
        Map<String, Double> genreIdf = genreIdf();

        Set<Long> candidateIds = new LinkedHashSet<>();
        Map<Long, List<AnchorHit>> cfHits = new HashMap<>();
        Map<Long, List<AnchorHit>> contentHits = new HashMap<>();
        Map<Long, SocialHit> socialHits = new HashMap<>();
        Map<Long, Integer> franchiseSteps = new HashMap<>();

        List<Long> anchorIds = profile.positiveAnchors().stream().map(Anchor::movieId).toList();

        // Canais 1 e 2: CF + Conteúdo pré-computados consolidados em 1 único round-trip (tb_movie_similarity channel IN (1, 2))
        if (!anchorIds.isEmpty()) {
            runChannel("cf-and-content", () -> {
                int precomputedCf = fetchPrecomputedBothChannels(anchorIds, excludedIds, candidateIds, cfHits, contentHits);
                if (precomputedCf == 0) {
                    // Fallback indexado ao vivo sobre as top 10 âncoras (usa ix_review_positive_movie)
                    List<Long> topAnchors = anchorIds.subList(0, Math.min(10, anchorIds.size()));
                    fetchLiveCfFallback(topAnchors, excludedIds, ignoreUserId, candidateIds, cfHits);
                }
            });
        }
        runChannel("keywords", () -> fetchByTopKeywords(profile, excludedIds, hoje, candidateIds));

        // Canal 3: Diretores e atores com maior afinidade + favoritos declarados
        runChannel("directors", () -> fetchByTopDirectors(profile, excludedIds, hoje, candidateIds));
        runChannel("actors", () -> fetchByTopActors(profile, excludedIds, hoje, candidateIds));

        // Canal 4: Franquias em progresso positivo (próximos 2 capítulos cronológicos)
        runChannel("franchises", () -> fetchFranchisesInProgress(profile, excludedIds, hoje, candidateIds, franchiseSteps));

        // Canal 5: Vizinhos de gosto (comunidade com alta correlação de notas)
        if (profile.userId() != null && profile.positiveMoviesCount() >= 3) {
            runChannel("taste-neighbors", () ->
                    fetchTasteNeighborsChannel(profile, excludedIds, ignoreUserId, hoje, candidateIds, socialHits));
        }

        // Canal 6: Pares de gênero / Cold-start / Questionário (apenas quando faltam candidatos ou perfil novo)
        if (candidateIds.size() < 120 && !anchorIds.isEmpty()) {
            runChannel("genre-pairs", () -> fetchByTopGenrePairs(profile, excludedIds, hoje, candidateIds));
        }
        if ((profile.positiveMoviesCount() < 8 || candidateIds.size() < 40)
                && profile.quizPreferences() != null && !profile.quizPreferences().vazia()) {
            runChannel("quiz", () -> fetchQuizCandidates(profile, excludedIds, hoje, candidateIds));
        }

        if (candidateIds.isEmpty()) {
            return CandidatePool.empty();
        }

        // Limita o pool antes da hidratação para manter latência estritamente O(1)
        List<Long> boundedIds = new ArrayList<>(candidateIds);
        if (boundedIds.size() > maxCandidates) {
            boundedIds = boundedIds.subList(0, maxCandidates);
        }
        Map<Long, MovieFeatures> hydrated = loadMovieFeatures(boundedIds);

        // Remove candidatos não estreados ou ainda sem avaliação confiável (anunciados/sem estreia real)
        Map<Long, MovieFeatures> eligible = new LinkedHashMap<>();
        for (Long id : boundedIds) {
            MovieFeatures mf = hydrated.get(id);
            if (mf == null || !mf.jaEstreou(hoje)) continue;
            if ((mf.tmdbRating() == null || mf.tmdbRating() <= 0.0) && mf.nitrateRatingCount() < 3) continue;
            if (mf.voteCount() != null && mf.voteCount() < 25 && mf.nitrateRatingCount() < 3) continue;
            eligible.put(id, mf);
        }

        // Completa contentHits estruturais para todos os candidatos recuperados (rápido: <=450 x <=24)
        for (MovieFeatures cand : eligible.values()) {
            if (!contentHits.containsKey(cand.id())) {
                List<AnchorHit> hits = new ArrayList<>();
                for (Anchor a : profile.positiveAnchors()) {
                    double sim = MovieFeatures.structuralSimilarity(cand, a.features(), genreIdf);
                    if (sim >= 0.14) hits.add(new AnchorHit(a.movieId(), sim, 1));
                }
                if (!hits.isEmpty()) contentHits.put(cand.id(), hits);
            }
        }

        // Sinais negativos CF (rejeitados + dispensados) consolidados em 1 único round-trip
        Map<Long, Double> negCfSim = new HashMap<>();
        Map<Long, Double> negDismissedSim = new HashMap<>();
        if (!eligible.isEmpty()) {
            fetchNegativeSignalsCombined(profile.rejectedAnchors(), profile.dismissedAnchors(),
                    eligible.keySet(), negCfSim, negDismissedSim);
        }

        Map<Long, Integer> likeCounts = new HashMap<>(eligible.size());
        for (MovieFeatures mf : eligible.values()) {
            likeCounts.put(mf.id(), mf.nitrateLikeCount());
        }

        return new CandidatePool(
                eligible,
                cfHits,
                contentHits,
                socialHits,
                franchiseSteps,
                negCfSim,
                negDismissedSim,
                likeCounts,
                totalActiveUsers(),
                genreIdf
        );
    }

    private void runChannel(String name, Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            log.warn("Canal de recomendação '{}' falhou: {}", name, e.getMessage());
        }
    }

    /** Busca vizinhos pré-computados CF (channel=2) e Conteúdo (channel=1) em uma única consulta indexada. */
    private int fetchPrecomputedBothChannels(List<Long> anchorIds,
                                             Set<Long> excludedIds,
                                             Set<Long> candidateIds,
                                             Map<Long, List<AnchorHit>> cfHits,
                                             Map<Long, List<AnchorHit>> contentHits) {
        MapSqlParameterSource params = new MapSqlParameterSource("anchors", anchorIds);
        int[] cfRows = {0};
        int[] cfTaken = {0};
        int[] contentTaken = {0};
        jdbc.query("""
                SELECT channel, movie_id, neighbor_id, score, common_count
                FROM (
                    SELECT channel, movie_id, neighbor_id, score, common_count,
                           ROW_NUMBER() OVER (PARTITION BY channel, movie_id ORDER BY score DESC) AS rn
                    FROM tb_movie_similarity
                    WHERE movie_id IN (:anchors) AND channel IN (1, 2)
                ) s
                WHERE s.rn <= 25
                ORDER BY s.channel DESC, s.score DESC
                """, params, rs -> {
            short ch = rs.getShort("channel");
            if (ch == CHANNEL_CF) {
                cfRows[0]++;
                if (cfTaken[0] >= 240) return;
                cfTaken[0]++;
            } else {
                if (contentTaken[0] >= 200) return;
                contentTaken[0]++;
            }
            long neighborId = rs.getLong("neighbor_id");
            if (excludedIds.contains(neighborId)) return;
            long anchorId = rs.getLong("movie_id");
            double score = rs.getDouble("score");
            int common = rs.getInt("common_count");
            candidateIds.add(neighborId);
            Map<Long, List<AnchorHit>> target = (ch == CHANNEL_CF) ? cfHits : contentHits;
            target.computeIfAbsent(neighborId, k -> new ArrayList<>())
                    .add(new AnchorHit(anchorId, score, common));
        });
        return cfRows[0];
    }

    /** Fallback CF indexado para quando tb_movie_similarity ainda não foi populada. */
    private void fetchLiveCfFallback(List<Long> anchorIds,
                                     Set<Long> excludedIds,
                                     Long ignoreUserId,
                                     Set<Long> candidateIds,
                                     Map<Long, List<AnchorHit>> cfHits) {
        if (anchorIds.isEmpty()) return;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("anchors", anchorIds)
                .addValue("ignoreUser", ignoreUserId == null ? -1L : ignoreUserId);
        jdbc.query("""
                WITH anchor_likes AS (
                    SELECT DISTINCT movie_id, user_id
                    FROM tb_review
                    WHERE movie_id IN (:anchors)
                      AND (liked = true OR rating >= 3.5)
                      AND user_id <> :ignoreUser
                ),
                anchor_totals AS (
                    SELECT movie_id, count(*) AS total_a
                    FROM anchor_likes
                    GROUP BY movie_id
                ),
                co_occurs AS (
                    SELECT al.movie_id AS anchor_id, r2.movie_id AS cand_id, count(DISTINCT r2.user_id) AS common_cnt
                    FROM anchor_likes al
                    JOIN tb_review r2 ON r2.user_id = al.user_id
                    WHERE (r2.liked = true OR r2.rating >= 3.5)
                      AND r2.movie_id <> al.movie_id
                    GROUP BY al.movie_id, r2.movie_id
                    HAVING count(DISTINCT r2.user_id) >= 2
                ),
                cand_totals AS (
                    SELECT movie_id, count(DISTINCT user_id) AS total_b
                    FROM tb_review
                    WHERE movie_id IN (SELECT DISTINCT cand_id FROM co_occurs)
                      AND (liked = true OR rating >= 3.5)
                      AND user_id <> :ignoreUser
                    GROUP BY movie_id
                )
                SELECT c.anchor_id, c.cand_id, c.common_cnt,
                       LEAST(1.0, (c.common_cnt / SQRT(CAST(at.total_a AS double precision) * CAST(ct.total_b AS double precision))) * 2.6)
                       * (c.common_cnt / (c.common_cnt + 2.0)) AS sim
                FROM co_occurs c
                JOIN anchor_totals at ON at.movie_id = c.anchor_id
                JOIN cand_totals ct ON ct.movie_id = c.cand_id
                ORDER BY sim DESC
                LIMIT 160
                """, params, rs -> {
            long candId = rs.getLong("cand_id");
            if (excludedIds.contains(candId)) return;
            long anchorId = rs.getLong("anchor_id");
            double sim = rs.getDouble("sim");
            int common = rs.getInt("common_cnt");
            candidateIds.add(candId);
            cfHits.computeIfAbsent(candId, k -> new ArrayList<>())
                    .add(new AnchorHit(anchorId, sim, common));
        });
    }

    private void fetchByTopDirectors(UserTasteProfile profile,
                                     Set<Long> excludedIds,
                                     LocalDate hoje,
                                     Set<Long> candidateIds) {
        Set<Long> dirIds = new LinkedHashSet<>();
        Set<Long> dirTmdbIds = new LinkedHashSet<>();
        Set<String> dirNames = new LinkedHashSet<>();

        for (EntityStats est : profile.topPositiveDirectors(8)) {
            if (est.localId() != null) {
                dirIds.add(est.localId());
            } else if (est.tmdbId() != null) {
                dirTmdbIds.add(est.tmdbId());
            } else if (est.displayName() != null) {
                dirNames.add(MovieFeatures.normalize(est.displayName()));
            }
        }
        profile.declaredDirectorsByName().values().forEach(fp -> {
            Long local = profile.findDirectorLocalId(fp.tmdbId(), fp.name());
            if (local != null) {
                dirIds.add(local);
            } else if (fp.tmdbId() != null) {
                dirTmdbIds.add(fp.tmdbId());
            } else if (fp.name() != null) {
                dirNames.add(MovieFeatures.normalize(fp.name()));
            }
        });

        // Resolve apenas favoritos/entidades ainda sem localId (evita Seq Scan desnecessário por lower(name))
        if (!dirTmdbIds.isEmpty()) {
            jdbc.query("SELECT id FROM tb_director WHERE tmdb_id IN (:tids)",
                    new MapSqlParameterSource("tids", dirTmdbIds),
                    rs -> { dirIds.add(rs.getLong("id")); });
        }
        if (!dirNames.isEmpty()) {
            jdbc.query("SELECT id FROM tb_director WHERE lower(name) IN (:names)",
                    new MapSqlParameterSource("names", dirNames),
                    rs -> { dirIds.add(rs.getLong("id")); });
        }
        if (dirIds.isEmpty()) return;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("dirIds", dirIds)
                .addValue("hoje", Date.valueOf(hoje))
                .addValue("anoAtual", hoje.getYear());
        jdbc.query("""
                SELECT id FROM (
                    SELECT m.id,
                           ROW_NUMBER() OVER (
                               PARTITION BY m.director_id
                               ORDER BY COALESCE(m.quality_prior, 0.5) DESC, m.rating DESC NULLS LAST, m.id
                           ) AS rn
                    FROM tb_movie m
                    WHERE m.director_id IN (:dirIds)
                      AND m.rating IS NOT NULL AND m.rating > 0
                      AND (m.vote_count IS NULL OR m.vote_count >= 25)
                      AND ((m.release_date IS NOT NULL AND m.release_date <= :hoje)
                           OR (m.release_date IS NULL AND m.release_year <= :anoAtual))
                ) t
                WHERE t.rn <= 12
                """, params, rs -> {
            long id = rs.getLong("id");
            if (!excludedIds.contains(id)) candidateIds.add(id);
        });
    }

    private void fetchByTopActors(UserTasteProfile profile,
                                  Set<Long> excludedIds,
                                  LocalDate hoje,
                                  Set<Long> candidateIds) {
        Set<Long> actorIds = new LinkedHashSet<>();
        Set<Long> actorTmdbIds = new LinkedHashSet<>();
        Set<String> actorNames = new LinkedHashSet<>();

        for (EntityStats est : profile.topPositiveActors(8)) {
            if (est.localId() != null) {
                actorIds.add(est.localId());
            } else if (est.tmdbId() != null) {
                actorTmdbIds.add(est.tmdbId());
            } else if (est.displayName() != null) {
                actorNames.add(MovieFeatures.normalize(est.displayName()));
            }
        }
        profile.declaredActorsByName().values().forEach(fp -> {
            Long local = profile.findActorLocalId(fp.tmdbId(), fp.name());
            if (local != null) {
                actorIds.add(local);
            } else if (fp.tmdbId() != null) {
                actorTmdbIds.add(fp.tmdbId());
            } else if (fp.name() != null) {
                actorNames.add(MovieFeatures.normalize(fp.name()));
            }
        });

        if (!actorTmdbIds.isEmpty()) {
            jdbc.query("SELECT id FROM tb_actor WHERE tmdb_id IN (:tids)",
                    new MapSqlParameterSource("tids", actorTmdbIds),
                    rs -> { actorIds.add(rs.getLong("id")); });
        }
        if (!actorNames.isEmpty()) {
            jdbc.query("SELECT id FROM tb_actor WHERE lower(name) IN (:names)",
                    new MapSqlParameterSource("names", actorNames),
                    rs -> { actorIds.add(rs.getLong("id")); });
        }
        if (actorIds.isEmpty()) return;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("actorIds", actorIds)
                .addValue("hoje", Date.valueOf(hoje))
                .addValue("anoAtual", hoje.getYear());
        jdbc.query("""
                SELECT movie_id FROM (
                    SELECT mc.movie_id,
                           ROW_NUMBER() OVER (
                               PARTITION BY mc.actor_id
                               ORDER BY (CASE WHEN mc.role = 'PROTAGONIST' THEN 0 ELSE 1 END),
                                        COALESCE(m.quality_prior, 0.5) DESC, m.rating DESC NULLS LAST, m.id
                           ) AS rn
                    FROM tb_movie_cast mc
                    JOIN tb_movie m ON m.id = mc.movie_id
                    WHERE mc.actor_id IN (:actorIds)
                      AND mc.role IN ('PROTAGONIST', 'SUPPORTING')
                      AND m.rating IS NOT NULL AND m.rating > 0
                      AND (m.vote_count IS NULL OR m.vote_count >= 25)
                      AND ((m.release_date IS NOT NULL AND m.release_date <= :hoje)
                           OR (m.release_date IS NULL AND m.release_year <= :anoAtual))
                ) t
                WHERE t.rn <= 10
                """, params, rs -> {
            long id = rs.getLong("movie_id");
            if (!excludedIds.contains(id)) candidateIds.add(id);
        });
    }

    private void fetchFranchisesInProgress(UserTasteProfile profile,
                                           Set<Long> excludedIds,
                                           LocalDate hoje,
                                           Set<Long> candidateIds,
                                           Map<Long, Integer> franchiseSteps) {
        List<Long> franchiseIds = profile.activePositiveFranchises().stream()
                .map(FranchiseAffinity::franchiseId)
                .filter(id -> id != null)
                .limit(10)
                .toList();
        if (franchiseIds.isEmpty()) return;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("fIds", franchiseIds)
                .addValue("hoje", Date.valueOf(hoje))
                .addValue("anoAtual", hoje.getYear());

        Map<Long, Integer> stepPerFranchise = new HashMap<>();
        jdbc.query("""
                SELECT m.id, m.franchise_id
                FROM tb_movie m
                WHERE m.franchise_id IN (:fIds)
                  AND m.rating IS NOT NULL AND m.rating > 0
                  AND (m.vote_count IS NULL OR m.vote_count >= 25)
                  AND ((m.release_date IS NOT NULL AND m.release_date <= :hoje)
                       OR (m.release_date IS NULL AND m.release_year <= :anoAtual))
                ORDER BY m.franchise_id, m.release_date ASC NULLS LAST, m.release_year ASC NULLS LAST, m.id
                """, params, rs -> {
            long mId = rs.getLong("id");
            if (excludedIds.contains(mId)) return;
            long fId = rs.getLong("franchise_id");
            int step = stepPerFranchise.merge(fId, 1, Integer::sum);
            if (step <= 2) {
                candidateIds.add(mId);
                franchiseSteps.put(mId, step);
            }
        });
    }

    private void fetchByTopKeywords(UserTasteProfile profile,
                                    Set<Long> excludedIds,
                                    LocalDate hoje,
                                    Set<Long> candidateIds) {
        List<Long> kwIds = profile.topPositiveKeywords(10).stream()
                .map(EntityStats::localId)
                .filter(id -> id != null)
                .toList();
        if (kwIds.isEmpty()) return;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("kwIds", kwIds)
                .addValue("hoje", Date.valueOf(hoje))
                .addValue("anoAtual", hoje.getYear());
        jdbc.query("""
                SELECT mk.movie_id
                FROM tb_movie_keyword mk
                JOIN tb_movie m ON m.id = mk.movie_id
                WHERE mk.keyword_id IN (:kwIds)
                  AND m.poster_path IS NOT NULL
                  AND ((m.release_date IS NOT NULL AND m.release_date <= :hoje)
                       OR (m.release_date IS NULL AND m.release_year <= :anoAtual))
                GROUP BY mk.movie_id, m.quality_prior, m.rating
                ORDER BY count(DISTINCT mk.keyword_id) DESC, COALESCE(m.quality_prior, 0.5) DESC, m.rating DESC NULLS LAST
                LIMIT 90
                """, params, rs -> {
            long id = rs.getLong("movie_id");
            if (!excludedIds.contains(id)) candidateIds.add(id);
        });
    }

    private void fetchByTopGenrePairs(UserTasteProfile profile,
                                      Set<Long> excludedIds,
                                      LocalDate hoje,
                                      Set<Long> candidateIds) {
        // Pega os top 3 gêneros mais específicos (afinidade * IDF) e busca os melhores filmes com >= 2 deles
        Map<String, Double> idf = genreIdf();
        List<Long> topGenreIds = profile.genreAffinities().entrySet().stream()
                .filter(e -> e.getValue().localId() != null && e.getValue().affinity(3.5) > 0.10)
                .sorted(Comparator.comparingDouble((Map.Entry<String, EntityStats> e) ->
                        e.getValue().affinity(3.5) * idf.getOrDefault(e.getKey(), 0.5)).reversed())
                .limit(4)
                .map(e -> e.getValue().localId())
                .toList();
        if (topGenreIds.isEmpty()) return;

        int minMatches = topGenreIds.size() >= 2 ? 2 : 1;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("gIds", topGenreIds)
                .addValue("minMatches", minMatches)
                .addValue("hoje", Date.valueOf(hoje))
                .addValue("anoAtual", hoje.getYear());
        jdbc.query("""
                SELECT m.id
                FROM tb_movie m
                JOIN tb_movie_genre mg ON mg.movie_id = m.id
                WHERE mg.genre_id IN (:gIds)
                  AND m.poster_path IS NOT NULL
                  AND ((m.release_date IS NOT NULL AND m.release_date <= :hoje)
                       OR (m.release_date IS NULL AND m.release_year <= :anoAtual))
                GROUP BY m.id, m.quality_prior, m.rating
                HAVING count(DISTINCT mg.genre_id) >= :minMatches
                ORDER BY COALESCE(m.quality_prior, 0.5) DESC, m.rating DESC NULLS LAST
                LIMIT 80
                """, params, rs -> {
            long id = rs.getLong("id");
            if (!excludedIds.contains(id)) candidateIds.add(id);
        });
    }

    private void fetchTasteNeighborsChannel(UserTasteProfile profile,
                                            Set<Long> excludedIds,
                                            Long ignoreUserId,
                                            LocalDate hoje,
                                            Set<Long> candidateIds,
                                            Map<Long, SocialHit> socialHits) {
        long targetUser = profile.userId();
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("uid", targetUser)
                .addValue("ignoreUser", ignoreUserId == null ? -1L : ignoreUserId)
                .addValue("hoje", Date.valueOf(hoje))
                .addValue("anoAtual", hoje.getYear());
        jdbc.query("""
                WITH my_ratings AS (
                    SELECT movie_id, rating
                    FROM (
                        SELECT DISTINCT ON (movie_id) movie_id, rating, watched_on, created_at
                        FROM tb_review
                        WHERE user_id = :uid AND rating IS NOT NULL
                        ORDER BY movie_id, watched_on DESC NULLS LAST, created_at DESC
                    ) r
                    ORDER BY abs(rating - 3.25) DESC, watched_on DESC NULLS LAST, created_at DESC
                    LIMIT 35
                ),
                neighbors AS (
                    SELECT r2.user_id,
                           count(DISTINCT r2.movie_id) AS common_cnt,
                           GREATEST(0.0, 1.0 - avg(abs(mr.rating - r2.rating)) / 4.5) AS affinity
                    FROM my_ratings mr
                    JOIN tb_review r2 ON r2.movie_id = mr.movie_id
                    WHERE r2.user_id <> :uid
                      AND r2.user_id <> :ignoreUser
                      AND r2.rating IS NOT NULL
                    GROUP BY r2.user_id
                    HAVING count(DISTINCT r2.movie_id) >= 3
                    ORDER BY (GREATEST(0.0, 1.0 - avg(abs(mr.rating - r2.rating)) / 4.5) * sqrt(count(DISTINCT r2.movie_id))) DESC
                    LIMIT 15
                ),
                neighbor_picks AS (
                    SELECT r.movie_id,
                           count(DISTINCT r.user_id) AS supporters,
                           sum(n.affinity * (CASE WHEN r.rating >= 4.5 THEN 1.0 WHEN r.liked THEN 0.85 ELSE 0.60 END)) AS weighted_sum
                    FROM neighbors n
                    JOIN tb_review r ON r.user_id = n.user_id
                    JOIN tb_movie m ON m.id = r.movie_id
                    WHERE (r.rating >= 4.0 OR r.liked = true)
                      AND n.affinity >= 0.60
                      AND m.rating IS NOT NULL AND m.rating > 0
                      AND (m.vote_count IS NULL OR m.vote_count >= 25)
                      AND ((m.release_date IS NOT NULL AND m.release_date <= :hoje)
                           OR (m.release_date IS NULL AND m.release_year <= :anoAtual))
                    GROUP BY r.movie_id
                    HAVING count(DISTINCT r.user_id) >= 2
                ),
                global_pop AS (
                    SELECT movie_id, count(DISTINCT user_id) AS global_likes
                    FROM tb_review
                    WHERE movie_id IN (SELECT movie_id FROM neighbor_picks)
                      AND (liked = true OR rating >= 3.5)
                    GROUP BY movie_id
                )
                SELECT p.movie_id,
                       p.supporters,
                       p.weighted_sum / SQRT(CAST(COALESCE(gp.global_likes, p.supporters) AS double precision) + 6.0) AS lift_score
                FROM neighbor_picks p
                LEFT JOIN global_pop gp ON gp.movie_id = p.movie_id
                ORDER BY lift_score DESC
                LIMIT 50
                """, params, rs -> {
            long mId = rs.getLong("movie_id");
            if (excludedIds.contains(mId)) return;
            int supporters = rs.getInt("supporters");
            double liftScore = rs.getDouble("lift_score");
            double norm = 1.0 - Math.exp(-1.15 * liftScore);
            candidateIds.add(mId);
            socialHits.put(mId, new SocialHit(norm, supporters));
        });
    }

    private void fetchQuizCandidates(UserTasteProfile profile,
                                     Set<Long> excludedIds,
                                     LocalDate hoje,
                                     Set<Long> candidateIds) {
        Set<String> quizGenreNames = new HashSet<>();
        for (String gId : profile.quizPreferences().genres()) {
            TasteQuiz.GenreOption opt = TasteQuiz.GENERO_POR_ID.get(gId);
            if (opt != null) quizGenreNames.add(opt.nome());
        }
        for (String ansId : profile.quizPreferences().answers()) {
            TasteQuiz.Option opt = TasteQuiz.OPCAO_POR_ID.get(ansId);
            if (opt != null) quizGenreNames.addAll(opt.filtro().generosDaResposta());
        }
        if (quizGenreNames.isEmpty()) return;

        // Resolve nomes normalizados para tb_genre.id (tb_genre tem apenas ~19 linhas)
        List<Long> genreIds = new ArrayList<>();
        jdbc.getJdbcTemplate().query("SELECT id, name FROM tb_genre", rs -> {
            String n = TasteQuiz.normalizar(rs.getString("name"));
            if (quizGenreNames.contains(n)) genreIds.add(rs.getLong("id"));
        });
        if (genreIds.isEmpty()) return;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("gIds", genreIds)
                .addValue("hoje", Date.valueOf(hoje))
                .addValue("anoAtual", hoje.getYear());
        jdbc.query("""
                SELECT m.id
                FROM tb_movie m
                JOIN tb_movie_genre mg ON mg.movie_id = m.id
                WHERE mg.genre_id IN (:gIds)
                  AND m.poster_path IS NOT NULL
                  AND ((m.release_date IS NOT NULL AND m.release_date <= :hoje)
                       OR (m.release_date IS NULL AND m.release_year <= :anoAtual))
                GROUP BY m.id, m.quality_prior, m.rating
                ORDER BY COALESCE(m.quality_prior, 0.5) DESC, m.rating DESC NULLS LAST
                LIMIT 100
                """, params, rs -> {
            long id = rs.getLong("id");
            if (!excludedIds.contains(id)) candidateIds.add(id);
        });
    }

    private void fetchNegativeSignalsCombined(List<MovieInteraction> rejected,
                                              List<MovieFeatures> dismissed,
                                              Set<Long> eligibleCandidateIds,
                                              Map<Long, Double> negCfSim,
                                              Map<Long, Double> negDismissedSim) {
        if (eligibleCandidateIds.isEmpty()) return;
        Map<Long, Double> rejWeights = new HashMap<>();
        for (MovieInteraction r : rejected) rejWeights.put(r.movieId(), r.combinedWeight());
        Set<Long> disSet = new HashSet<>();
        for (MovieFeatures d : dismissed) {
            if (d != null && d.id() != null) disSet.add(d.id());
        }
        Set<Long> allNegIds = new HashSet<>(rejWeights.size() + disSet.size());
        allNegIds.addAll(rejWeights.keySet());
        allNegIds.addAll(disSet);
        if (allNegIds.isEmpty()) return;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("negIds", allNegIds)
                .addValue("candIds", eligibleCandidateIds)
                .addValue("channel", CHANNEL_CF);
        jdbc.query("""
                SELECT movie_id, neighbor_id, score
                FROM tb_movie_similarity
                WHERE movie_id IN (:negIds)
                  AND neighbor_id IN (:candIds)
                  AND channel = :channel
                """, params, rs -> {
            long negId = rs.getLong("movie_id");
            long candId = rs.getLong("neighbor_id");
            double sim = rs.getDouble("score");
            Double w = rejWeights.get(negId);
            if (w != null) {
                negCfSim.merge(candId, sim * w, Double::sum);
            }
            if (disSet.contains(negId)) {
                negDismissedSim.merge(candId, sim * 0.6, Double::sum);
            }
        });
    }
}

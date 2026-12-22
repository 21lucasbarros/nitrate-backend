package com.lucasbarros.nitrate.recommender.hybrid;

import com.lucasbarros.nitrate.config.SegundoPlano;
import com.lucasbarros.nitrate.services.RecommendationService;
import com.lucasbarros.nitrate.tmdb.TmdbClient;
import com.lucasbarros.nitrate.tmdb.TmdbImportService;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieDetailDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Jobs de pré-processamento offline/incremental da arquitetura híbrida:
 * 1. Backfill SQL instantâneo de quality_prior (sem chamar TMDB);
 * 2. Pré-cálculo batch de similaridade colaborativa Item-Item (Adjusted Cosine sobre notas centralizadas por usuário);
 * 3. Pré-cálculo incremental de similaridade de conteúdo só das sementes (Top-30 via features esparsas, sem scan de Drama);
 * 4. Backfill priorizado de metadados do TMDB (vote_count, popularity, idioma, duração, keywords, tmdb_id de pessoas).
 */
@Service
public class SimilarityPrecomputeService {

    private static final Logger log = LoggerFactory.getLogger(SimilarityPrecomputeService.class);
    private static final int TOP_K_NEIGHBORS = 30;
    private static final int MIN_CF_COMMON_USERS = 2;
    private static final double CF_SHRINKAGE = 2.5;
    private static final Duration CF_REFRESH_INTERVAL = Duration.ofHours(6);

    private final NamedParameterJdbcTemplate jdbc;
    private final PostgresCandidateSource candidateSource;
    private final TmdbClient tmdbClient;
    private final TmdbImportService tmdbImportService;
    private final SegundoPlano segundoPlano;
    private final TransactionTemplate transactionTemplate;
    private final RecommendationService recommendationService;
    private final AtomicBoolean rodando = new AtomicBoolean(false);

    public SimilarityPrecomputeService(NamedParameterJdbcTemplate jdbc,
                                       PostgresCandidateSource candidateSource,
                                       TmdbClient tmdbClient,
                                       TmdbImportService tmdbImportService,
                                       SegundoPlano segundoPlano,
                                       TransactionTemplate transactionTemplate,
                                       @Lazy RecommendationService recommendationService) {
        this.jdbc = jdbc;
        this.candidateSource = candidateSource;
        this.tmdbClient = tmdbClient;
        this.tmdbImportService = tmdbImportService;
        this.segundoPlano = segundoPlano;
        this.transactionTemplate = transactionTemplate;
        this.recommendationService = recommendationService;
    }

    public record PrecomputeResult(int moviesProcessed, int similarityRowsUpserted, long millis) {}
    public record BackfillResult(int moviesEnriched, int failures, long millis) {}

    /**
     * Ao subir a API (no IntelliJ ou em produção), aquece automaticamente em segundo plano sem travar o boot:
     * 1. Preenche quality_prior em lotes seguros (se houver filmes antigos sem valor);
     * 2. Pré-computa CF Item-Item se ainda não existir ou estiver vencido (> 6h);
     * 3. Pré-computa conteúdo incremental para filmes ativos;
     * 4. Enriquece um lote priorizado de metadados (vote_count + keywords) dos filmes em diários.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void aquecerNoInicio() {
        segundoPlano.enviar(this::executarCicloAutomatico, "aquecer-recomendacao-hibrida");
    }

    /** Mantém CF e conteúdo atualizados periodicamente em produção sem depender de cron externo. */
    @Scheduled(fixedDelay = 6 * 60 * 60 * 1000L, initialDelay = 6 * 60 * 60 * 1000L)
    public void atualizarPeriodicamente() {
        segundoPlano.enviar(this::executarCicloAutomatico, "atualizar-recomendacao-hibrida");
    }

    private void executarCicloAutomatico() {
        if (!rodando.compareAndSet(false, true)) return;
        try {
            log.info("Recomendação híbrida: iniciando preparação automática em segundo plano...");
            boolean mudouAlgo = false;

            int qp = backfillQualityPriorSql();
            if (qp > 0) mudouAlgo = true;

            if (cfPrecisaAtualizar()) {
                PrecomputeResult cf = precomputeCollaborativeSimilarity();
                if (cf.similarityRowsUpserted() > 0) mudouAlgo = true;
            }

            PrecomputeResult content = precomputeContentSimilarity(1500);
            if (content.moviesProcessed() > 0) mudouAlgo = true;

            // Enriquece metadados (vote_count, idioma, keywords) de um lote priorizado de filmes em diários
            BackfillResult meta = backfillMetadataFromTmdb(80);
            if (meta.moviesEnriched() > 0) {
                mudouAlgo = true;
                // Recomputa conteúdo para os filmes recém-enriquecidos com keywords
                precomputeContentSimilarity(meta.moviesEnriched());
            }

            if (mudouAlgo) {
                candidateSource.evictAllMovies();
                recommendationService.invalidarTodos();
            }
            log.info("Recomendação híbrida: preparação automática concluída (qualityPrior={}, conteudo={}, metadadosTmdb={}).",
                    qp, content.moviesProcessed(), meta.moviesEnriched());
        } catch (Exception e) {
            log.warn("Recomendação híbrida: falha na preparação automática: {}", e.getMessage());
        } finally {
            rodando.set(false);
        }
    }

    private boolean cfPrecisaAtualizar() {
        Timestamp ultimo = jdbc.getJdbcTemplate().queryForObject(
                "SELECT max(updated_at) FROM tb_movie_similarity WHERE channel = ?",
                Timestamp.class, PostgresCandidateSource.CHANNEL_CF);
        return ultimo == null || ultimo.toInstant().plus(CF_REFRESH_INTERVAL).isBefore(Instant.now());
    }

    /**
     * Preenche quality_prior em lotes de 25 mil linhas (sem travar a tabela nem chamar o TMDB),
     * ativando imediatamente o índice ix_movie_quality_prior.
     */
    public int backfillQualityPriorSql() {
        int totalUpdated = 0;
        while (true) {
            Integer batch = transactionTemplate.execute(status -> jdbc.getJdbcTemplate().update("""
                    UPDATE tb_movie
                    SET quality_prior = CASE
                        WHEN rating IS NULL OR rating <= 0 THEN 0.5
                        ELSE GREATEST(0.0, LEAST(1.0, ROUND(
                            ((((COALESCE(vote_count, 60)::double precision * rating + 250.0 * 6.5)
                               / (COALESCE(vote_count, 60)::double precision + 250.0)) - 4.0) / 5.0)::numeric, 4
                        )::double precision))
                    END
                    WHERE id IN (
                        SELECT id FROM tb_movie WHERE quality_prior IS NULL LIMIT 25000
                    )
                    """));
            int count = batch == null ? 0 : batch;
            totalUpdated += count;
            if (count < 25_000) break;
        }
        if (totalUpdated > 0) {
            log.info("Quality prior preenchido para {} filme(s).", totalUpdated);
        }
        return totalUpdated;
    }

    /**
     * Pré-computa a tabela tb_movie_similarity (channel=2, CF Item-Item) usando Adjusted Cosine
     * sobre notas centralizadas por usuário (e curtidas), gravando apenas Top-30 vizinhos por filme.
     * Consome pouquíssima memória porque opera apenas sobre filmes com interações reais.
     */
    public PrecomputeResult precomputeCollaborativeSimilarity() {
        long start = System.currentTimeMillis();

        // 1. Lê o último registro por (user_id, movie_id) com opinião real
        Map<Long, List<double[]>> rawByUser = new HashMap<>();
        jdbc.getJdbcTemplate().query("""
                SELECT DISTINCT ON (user_id, movie_id)
                       user_id, movie_id, rating, liked
                FROM tb_review
                WHERE rating IS NOT NULL OR liked = true
                ORDER BY user_id, movie_id, watched_on DESC NULLS LAST, created_at DESC
                """, rs -> {
            long uid = rs.getLong("user_id");
            long mid = rs.getLong("movie_id");
            Double rating = (Double) rs.getObject("rating");
            boolean liked = rs.getBoolean("liked");
            double val = rating != null ? rating : (liked ? 4.2 : 3.0);
            rawByUser.computeIfAbsent(uid, k -> new ArrayList<>())
                    .add(new double[]{mid, val, liked ? 1.0 : 0.0});
        });

        // 2. Centraliza notas por usuário (suavização bayesiana da média pessoal)
        Map<Long, Map<Long, Double>> userCentered = new HashMap<>(rawByUser.size());
        Map<Long, Map<Long, Double>> movieUsers = new HashMap<>();
        Map<Long, Double> movieNormSq = new HashMap<>();

        for (Map.Entry<Long, List<double[]>> e : rawByUser.entrySet()) {
            long uid = e.getKey();
            List<double[]> items = e.getValue();
            double sum = 0.0;
            for (double[] it : items) sum += it[1];
            double smoothMean = (sum + 5.0 * 3.5) / (items.size() + 5.0);

            Map<Long, Double> uMap = new HashMap<>(items.size());
            for (double[] it : items) {
                long mid = (long) it[0];
                double rating = it[1];
                boolean liked = it[2] > 0.5;
                double centered = (rating - smoothMean) / 2.0 + (liked ? 0.25 : 0.0);
                // Garante sinal positivo para filmes claramente aprovados
                if (liked || rating >= 4.0) centered = Math.max(centered, 0.35);
                if (centered <= 0.05) continue;
                uMap.put(mid, centered);
                movieUsers.computeIfAbsent(mid, k -> new HashMap<>()).put(uid, centered);
                movieNormSq.merge(mid, centered * centered, Double::sum);
            }
            if (!uMap.isEmpty()) userCentered.put(uid, uMap);
        }

        // 3. Calcula Top-30 vizinhos para cada filme com >= MIN_CF_COMMON_USERS usuários
        List<Object[]> batchRows = new ArrayList<>();
        int moviesProcessed = 0;

        for (Map.Entry<Long, Map<Long, Double>> entry : movieUsers.entrySet()) {
            long mA = entry.getKey();
            Map<Long, Double> usersA = entry.getValue();
            if (usersA.size() < MIN_CF_COMMON_USERS) continue;
            double normA = movieNormSq.getOrDefault(mA, 0.0);
            if (normA <= 0.0) continue;

            Map<Long, Double> dots = new HashMap<>();
            Map<Long, Integer> commons = new HashMap<>();
            for (Map.Entry<Long, Double> ue : usersA.entrySet()) {
                long uid = ue.getKey();
                double wA = ue.getValue();
                Map<Long, Double> otherMovies = userCentered.get(uid);
                if (otherMovies == null) continue;
                for (Map.Entry<Long, Double> me : otherMovies.entrySet()) {
                    long mB = me.getKey();
                    if (mB == mA) continue;
                    dots.merge(mB, wA * me.getValue(), Double::sum);
                    commons.merge(mB, 1, Integer::sum);
                }
            }

            List<double[]> neighbors = new ArrayList<>();
            for (Map.Entry<Long, Double> de : dots.entrySet()) {
                long mB = de.getKey();
                int common = commons.getOrDefault(mB, 0);
                if (common < MIN_CF_COMMON_USERS) continue;
                double normB = movieNormSq.getOrDefault(mB, 0.0);
                if (normB <= 0.0) continue;
                double cosine = de.getValue() / Math.sqrt(normA * normB);
                double shrinkage = common / (common + CF_SHRINKAGE);
                double sim = Math.min(1.0, cosine * 2.5) * shrinkage;
                if (sim >= 0.04) {
                    neighbors.add(new double[]{mB, sim, common});
                }
            }
            if (neighbors.isEmpty()) continue;

            neighbors.sort(Comparator.comparingDouble((double[] a) -> a[1]).reversed());
            int lim = Math.min(TOP_K_NEIGHBORS, neighbors.size());
            for (int i = 0; i < lim; i++) {
                double[] n = neighbors.get(i);
                batchRows.add(new Object[]{mA, (long) n[0], PostgresCandidateSource.CHANNEL_CF, (float) n[1], (int) n[2]});
            }
            moviesProcessed++;
        }

        // Substitui snapshot CF em transação única (limpa pares obsoletos)
        transactionTemplate.executeWithoutResult(status -> {
            jdbc.getJdbcTemplate().update("DELETE FROM tb_movie_similarity WHERE channel = ?", PostgresCandidateSource.CHANNEL_CF);
            upsertBatch(batchRows);
        });

        long elapsed = System.currentTimeMillis() - start;
        log.info("CF pré-computado: {} filmes, {} arestas Top-K em {} ms.", moviesProcessed, batchRows.size(), elapsed);
        return new PrecomputeResult(moviesProcessed, batchRows.size(), elapsed);
    }

    /**
     * Sementes sujas: filmes que podem virar âncora e ainda não têm os vizinhos de conteúdo calculados.
     * O canal 1 só é lido com WHERE movie_id IN (:anchors) (PostgresCandidateSource.fetchPrecomputedBothChannels),
     * e as âncoras saem só de reviews, Top 5 favoritos e sementes do questionário (UserTasteProfile.build);
     * a watchlist não vira âncora. Prioridade: review, depois favorito, depois questionário.
     */
    static final String SEMENTES_SUJAS_SQL = """
            WITH sementes AS (
                SELECT movie_id, 0 AS prioridade FROM tb_review
                UNION ALL
                SELECT movie_id, 1 FROM tb_favorite_film
                UNION ALL
                SELECT movie_id, 2 FROM tb_taste_seed WHERE movie_id IS NOT NULL
            )
            SELECT m.id
            FROM tb_movie m
            JOIN (SELECT movie_id, min(prioridade) AS prioridade FROM sementes GROUP BY movie_id) s
              ON s.movie_id = m.id
            WHERE m.sim_dirty = true
            ORDER BY s.prioridade, COALESCE(m.quality_prior, 0.5) DESC, m.id
            LIMIT :lim
            """;

    // parte das sementes (poucas) e não dos sujos (centenas de milhares)
    static final String CONTAR_SEMENTES_SUJAS_SQL = """
            SELECT count(*)
            FROM tb_movie m
            JOIN (SELECT movie_id FROM tb_review
                  UNION
                  SELECT movie_id FROM tb_favorite_film
                  UNION
                  SELECT movie_id FROM tb_taste_seed WHERE movie_id IS NOT NULL) s
              ON s.movie_id = m.id
            WHERE m.sim_dirty = true
            """;

    /**
     * Pré-computa similaridade de conteúdo (channel=1, Top-30) só para as sementes marcadas com
     * sim_dirty=true. Os filmes que nunca viram âncora ficam sujos e sem cálculo: nada os lê. Um filme
     * que vira semente (review, favorito ou questionário) e ainda está sujo entra no próximo ciclo.
     * Filme já processado não é recalculado.
     *
     * Limitação conhecida: POST /recommendations aceita likedMovieIds quaisquer como âncoras; um filme
     * enviado ali que não seja semente pode não ter linhas no canal 1 e perde só esses candidatos
     * pré-computados (a similaridade estrutural e os outros canais continuam). O fluxo principal,
     * /users/me/recommendations, usa só sementes.
     */
    public PrecomputeResult precomputeContentSimilarity(int batchLimit) {
        long start = System.currentTimeMillis();
        int lim = Math.max(1, Math.min(batchLimit, 5000));

        List<Long> dirtyIds = jdbc.queryForList(SEMENTES_SUJAS_SQL, new MapSqlParameterSource("lim", lim), Long.class);

        if (dirtyIds.isEmpty()) {
            log.info("Conteúdo pré-computado: nenhuma semente suja.");
            return new PrecomputeResult(0, 0, System.currentTimeMillis() - start);
        }
        PostgresCandidateSource.ContagemDeFeatures featuresAntes = candidateSource.contagemDeFeatures();

        Map<String, Double> genreIdf = candidateSource.genreIdf();
        Map<Long, MovieFeatures> dirtyFeatures = candidateSource.loadMovieFeatures(dirtyIds);
        List<Object[]> upsertRows = new ArrayList<>();

        for (Long mId : dirtyIds) {
            MovieFeatures mf = dirtyFeatures.get(mId);
            if (mf == null) continue;

            // Recupera candidatos esparsos (mesmo diretor, franquia, elenco principal/coadjuvante ou keywords)
            Set<Long> sparseNeighborIds = findSparseContentNeighbors(mf);
            if (sparseNeighborIds.isEmpty()) continue;

            Map<Long, MovieFeatures> neighborFeatures = candidateSource.loadMovieFeatures(sparseNeighborIds);
            List<double[]> scored = new ArrayList<>(neighborFeatures.size());
            for (MovieFeatures other : neighborFeatures.values()) {
                double sim = MovieFeatures.structuralSimilarity(mf, other, genreIdf);
                if (sim >= 0.16) {
                    scored.add(new double[]{other.id(), sim});
                }
            }
            scored.sort(Comparator.comparingDouble((double[] a) -> a[1]).reversed());
            int top = Math.min(TOP_K_NEIGHBORS, scored.size());
            for (int i = 0; i < top; i++) {
                upsertRows.add(new Object[]{mId, (long) scored.get(i)[0],
                        PostgresCandidateSource.CHANNEL_CONTENT, (float) scored.get(i)[1], 1});
            }
        }

        // Remove antigos de conteúdo só para o lote processado e grava os novos em transação única
        transactionTemplate.executeWithoutResult(status -> {
            jdbc.update("DELETE FROM tb_movie_similarity WHERE channel = :ch AND movie_id IN (:ids)",
                    new MapSqlParameterSource()
                            .addValue("ch", PostgresCandidateSource.CHANNEL_CONTENT)
                            .addValue("ids", dirtyIds));
            upsertBatch(upsertRows);
            jdbc.update("UPDATE tb_movie SET sim_dirty = false WHERE id IN (:ids)",
                    new MapSqlParameterSource("ids", dirtyIds));
        });

        long elapsed = System.currentTimeMillis() - start;
        // features lidas do banco é o que pesa na transferência; inclui o que a home pedir em paralelo
        PostgresCandidateSource.ContagemDeFeatures features = candidateSource.contagemDeFeatures().desde(featuresAntes);
        Long restantes = contarSementesSujas();
        log.info("Conteúdo pré-computado: {} sementes, {} arestas Top-K em {} ms; features {} do banco e {} do cache; sementes sujas restantes: {}.",
                dirtyIds.size(), upsertRows.size(), elapsed, features.doBanco(), features.doCache(), restantes);
        return new PrecomputeResult(dirtyIds.size(), upsertRows.size(), elapsed);
    }

    /** só para o log: uma falha aqui não pode derrubar o resto do ciclo */
    private Long contarSementesSujas() {
        try {
            return jdbc.getJdbcTemplate().queryForObject(CONTAR_SEMENTES_SUJAS_SQL, Long.class);
        } catch (RuntimeException e) {
            log.warn("Não deu para contar as sementes sujas: {}", e.getMessage());
            return null;
        }
    }

    private Set<Long> findSparseContentNeighbors(MovieFeatures mf) {
        Set<Long> ids = new LinkedHashSet<>();

        if (mf.franchiseId() != null) {
            jdbc.query("SELECT id FROM tb_movie WHERE franchise_id = :fid AND id <> :mid LIMIT 25",
                    new MapSqlParameterSource().addValue("fid", mf.franchiseId()).addValue("mid", mf.id()),
                    rs -> { ids.add(rs.getLong("id")); });
        }
        if (mf.directorId() != null) {
            jdbc.query("SELECT id FROM tb_movie WHERE director_id = :did AND id <> :mid ORDER BY COALESCE(quality_prior, 0.5) DESC LIMIT 30",
                    new MapSqlParameterSource().addValue("did", mf.directorId()).addValue("mid", mf.id()),
                    rs -> { ids.add(rs.getLong("id")); });
        }
        List<Long> actorIds = mf.cast().stream()
                .filter(c -> c.actorId() != null && c.role().getRelevance() >= 0.6)
                .map(MovieFeatures.CastFeature::actorId)
                .limit(5)
                .toList();
        if (!actorIds.isEmpty()) {
            jdbc.query("""
                    SELECT mc.movie_id
                    FROM tb_movie_cast mc
                    JOIN tb_movie m ON m.id = mc.movie_id
                    WHERE mc.actor_id IN (:aids) AND mc.movie_id <> :mid AND mc.role IN ('PROTAGONIST', 'SUPPORTING')
                    GROUP BY mc.movie_id, m.quality_prior
                    ORDER BY count(DISTINCT mc.actor_id) DESC, COALESCE(m.quality_prior, 0.5) DESC
                    LIMIT 50
                    """, new MapSqlParameterSource().addValue("aids", actorIds).addValue("mid", mf.id()),
                    rs -> { ids.add(rs.getLong("movie_id")); });
        }
        List<Long> kwIds = mf.keywords().stream()
                .map(MovieFeatures.IdName::id)
                .filter(id -> id != null)
                .limit(10)
                .toList();
        if (!kwIds.isEmpty()) {
            jdbc.query("""
                    SELECT mk.movie_id
                    FROM tb_movie_keyword mk
                    JOIN tb_movie m ON m.id = mk.movie_id
                    WHERE mk.keyword_id IN (:kids) AND mk.movie_id <> :mid
                    GROUP BY mk.movie_id, m.quality_prior
                    ORDER BY count(DISTINCT mk.keyword_id) DESC, COALESCE(m.quality_prior, 0.5) DESC
                    LIMIT 60
                    """, new MapSqlParameterSource().addValue("kids", kwIds).addValue("mid", mf.id()),
                    rs -> { ids.add(rs.getLong("movie_id")); });
        }
        return ids;
    }

    private void upsertBatch(List<Object[]> rows) {
        if (rows.isEmpty()) return;
        String sql = """
                INSERT INTO tb_movie_similarity (movie_id, neighbor_id, channel, score, common_count, updated_at)
                VALUES (?, ?, ?, ?, ?, now())
                ON CONFLICT (movie_id, channel, neighbor_id)
                DO UPDATE SET score = EXCLUDED.score, common_count = EXCLUDED.common_count, updated_at = now()
                """;
        for (int i = 0; i < rows.size(); i += 1000) {
            List<Object[]> chunk = rows.subList(i, Math.min(i + 1000, rows.size()));
            jdbc.getJdbcTemplate().batchUpdate(sql, chunk);
        }
    }

    /**
     * Backfill priorizado de metadados do TMDB (vote_count, popularity, idioma, runtime, keywords,
     * tmdb_id de diretor/atores): começa pelos filmes presentes em diários, favoritos e watchlists.
     */
    public BackfillResult backfillMetadataFromTmdb(int limit) {
        long start = System.currentTimeMillis();
        int lim = Math.max(1, Math.min(limit, 500));

        List<Object[]> targets = jdbc.query("""
                SELECT m.id, m.tmdb_id
                FROM tb_movie m
                WHERE m.tmdb_id IS NOT NULL
                  AND m.vote_count IS NULL
                ORDER BY (CASE WHEN EXISTS (SELECT 1 FROM tb_review r WHERE r.movie_id = m.id) THEN 0
                               WHEN EXISTS (SELECT 1 FROM tb_favorite_film f WHERE f.movie_id = m.id) THEN 1
                               WHEN EXISTS (SELECT 1 FROM tb_watchlist w WHERE w.movie_id = m.id) THEN 2
                               ELSE 3 END),
                         m.rating DESC NULLS LAST,
                         m.id
                LIMIT :lim
                """, new MapSqlParameterSource("lim", lim), (rs, rowNum) -> new Object[]{rs.getLong("id"), rs.getLong("tmdb_id")});

        int enriched = 0;
        int failures = 0;
        for (Object[] row : targets) {
            long id = (Long) row[0];
            long tmdbId = (Long) row[1];
            try {
                // Busca no TMDB fora da transação (não segura conexão do pool durante I/O HTTP)
                TmdbMovieDetailDTO detail = tmdbClient.buscarDetalhesComCreditos(tmdbId);
                if (tmdbImportService.enriquecerMetadadosPorId(id, detail)) {
                    candidateSource.evictMovie(id);
                    enriched++;
                }
            } catch (RuntimeException e) {
                failures++;
                log.warn("Falha no backfill de metadados do filme {}: {}", id, e.getMessage());
            }
        }
        return new BackfillResult(enriched, failures, System.currentTimeMillis() - start);
    }
}

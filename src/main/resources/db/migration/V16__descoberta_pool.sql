-- Pool curado da seção "Descubra algo novo" (DiscoveryService): atualizado periodicamente em
-- segundo plano com sinais de TMDB, Trakt/Rotten Tomatoes e comunidade Nitrate. Guardar o snapshot
-- aqui evita cold start após deploy/restart e mantém GET /movies/discover instantâneo. Idempotente.

CREATE TABLE IF NOT EXISTS tb_discovery_pool (
    tmdb_id bigint NOT NULL,
    title character varying(255) NOT NULL,
    release_year integer,
    release_date date,
    poster_path character varying(255),
    backdrop_path character varying(255),
    overview character varying(1000),
    original_language character varying(16),
    director character varying(255),
    genres character varying(500),
    tmdb_rating double precision,
    vote_count integer NOT NULL DEFAULT 0,
    popularity double precision NOT NULL DEFAULT 0,
    rt_critics integer,
    rt_critics_state character varying(32),
    rt_audience integer,
    rt_audience_state character varying(32),
    rt_url character varying(500),
    nitrate_rating double precision,
    nitrate_recent_count integer NOT NULL DEFAULT 0,
    in_official_list boolean NOT NULL DEFAULT false,
    in_theaters_br boolean NOT NULL DEFAULT false,
    trending_tmdb boolean NOT NULL DEFAULT false,
    trending_trakt boolean NOT NULL DEFAULT false,
    category character varying(32) NOT NULL,
    reason character varying(120) NOT NULL,
    discovery_score double precision NOT NULL DEFAULT 0,
    updated_at timestamp(6) with time zone NOT NULL DEFAULT now(),
    PRIMARY KEY (tmdb_id)
);

CREATE INDEX IF NOT EXISTS idx_discovery_pool_score ON tb_discovery_pool (discovery_score DESC);

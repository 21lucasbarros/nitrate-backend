-- Os filmes e séries que o TMDB não tem (404) ou que não têm nenhum título lá (ver
-- TitulosAlternativos): sem nenhuma linha em tb_titulo_alternativo, eles voltavam ao topo de cada
-- lote do preenchimento do catálogo e a cada busca, e iam ao TMDB de novo toda vez. Marcados aqui,
-- não são mais pedidos. Idempotente.

CREATE TABLE IF NOT EXISTS tb_titulo_alternativo_ausente (
    tipo character varying(10) NOT NULL,
    tmdb_id bigint NOT NULL,
    created_at timestamp(6) with time zone DEFAULT now(),
    PRIMARY KEY (tipo, tmdb_id)
);

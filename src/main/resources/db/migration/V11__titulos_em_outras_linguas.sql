-- Busca em qualquer língua (ver TitulosAlternativos): os títulos de cada filme e série em todas as
-- línguas que o TMDB conhece (o original, as traduções e os alternativos), para "Cadena perpetua" e
-- "The Shawshank Redemption" acharem Um Sonho de Liberdade. Guarda pelo id do TMDB, então serve
-- também de cache para os títulos que ainda não estão no Nitrate. Idempotente.

CREATE TABLE IF NOT EXISTS tb_titulo_alternativo (
    tipo character varying(10) NOT NULL,
    tmdb_id bigint NOT NULL,
    titulo text NOT NULL,
    PRIMARY KEY (tipo, tmdb_id, titulo)
);

-- como os índices do V7: atende o LIKE '%termo%' e o <% da busca local
CREATE INDEX IF NOT EXISTS ix_titulo_alternativo_busca ON tb_titulo_alternativo USING gin (busca_normalizar(titulo) gin_trgm_ops);

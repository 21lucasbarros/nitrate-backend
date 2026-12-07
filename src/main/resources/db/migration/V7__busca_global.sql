-- Busca global (ver SearchService): o que já está no banco (franquias, gêneros e os filmes e séries
-- importados) é procurado sem acento nem caixa e com tolerância a erro de digitação, por trigramas.
-- Idempotente.

CREATE EXTENSION IF NOT EXISTS unaccent;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- o unaccent é STABLE (depende do dicionário) e índice só aceita função IMMUTABLE: esta fixa o
-- dicionário. Minúsculas, sem acento e sem pontuação, como o BuscaTolerante.normalizar do Java,
-- para o termo e os nomes serem comparados do mesmo jeito dos dois lados
CREATE OR REPLACE FUNCTION busca_normalizar(texto text) RETURNS text
    LANGUAGE sql IMMUTABLE PARALLEL SAFE STRICT
AS $$
SELECT trim(regexp_replace(
        regexp_replace(lower(public.unaccent('public.unaccent'::regdictionary, texto)), '[''’`´]', '', 'g'),
        '[^[:alnum:]]+', ' ', 'g'))
$$;

-- GIN de trigramas: atende o LIKE '%termo%' e o operador <% (semelhança por palavra) das consultas
CREATE INDEX IF NOT EXISTS ix_movie_title_busca ON tb_movie USING gin (busca_normalizar(title) gin_trgm_ops);
CREATE INDEX IF NOT EXISTS ix_series_name_busca ON tb_series USING gin (busca_normalizar(name) gin_trgm_ops);
CREATE INDEX IF NOT EXISTS ix_franchise_name_busca ON tb_franchise USING gin (busca_normalizar(name) gin_trgm_ops);
CREATE INDEX IF NOT EXISTS ix_genre_name_busca ON tb_genre USING gin (busca_normalizar(name) gin_trgm_ops);

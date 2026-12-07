-- Página da franquia: endereço legível ("toy-story") e o id da coleção no TMDB, que traz todos os
-- filmes da saga. Os dois ficam nulos nas franquias que já existiam: o slug é preenchido na subida
-- (FranchiseService) e o id da coleção na primeira vez que alguém abre a página. Idempotente.

ALTER TABLE tb_franchise ADD COLUMN IF NOT EXISTS slug varchar(120);
ALTER TABLE tb_franchise ADD COLUMN IF NOT EXISTS tmdb_collection_id bigint;

CREATE UNIQUE INDEX IF NOT EXISTS ux_franchise_slug ON tb_franchise (slug);
-- sem unique: se o TMDB renomear uma coleção, o nome novo vira outra franquia com o mesmo id
CREATE INDEX IF NOT EXISTS ix_franchise_tmdb_collection ON tb_franchise (tmdb_collection_id);

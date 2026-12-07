-- Relíquias de era (o 007 de cada ator): o assunto da conquista é o ator, e a franquia fica nesta
-- coluna. Nula nas outras conquistas. Idempotente.

ALTER TABLE tb_user_achievement ADD COLUMN IF NOT EXISTS franchise_tmdb_id bigint;

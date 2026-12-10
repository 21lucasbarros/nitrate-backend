-- Busca de perfis sem acento nem caixa e com tolerância a pequenas variações (ver UserRepository.pesquisar).
-- Reutiliza a função busca_normalizar e a extensão pg_trgm criadas em V7. Idempotente.

CREATE INDEX IF NOT EXISTS ix_user_username_busca ON tb_user USING gin (busca_normalizar(username) gin_trgm_ops);
CREATE INDEX IF NOT EXISTS ix_user_name_busca ON tb_user USING gin (busca_normalizar(name) gin_trgm_ops);

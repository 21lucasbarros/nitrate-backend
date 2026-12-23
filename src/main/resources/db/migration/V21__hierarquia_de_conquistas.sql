-- Hierarquia das conquistas (ver Hierarquia e AchievementService): dentro de um universo, as partes e
-- as franquias absorvidas por ele viram capítulos (chapter_of, a chave do universo), e a era de uma
-- franquia que se divide em sagas é arquivada (retired_at). Nenhuma linha muda aqui: quem preenche as
-- colunas é a reclassificação na subida, a partir do catálogo. A data de cada conquista e os avisos do
-- sino não mudam. A volta está em docs/conquistas/ROLLBACK_V21.sql.

-- 1. cópia de segurança, antes de qualquer mudança (e antes da reclassificação, que roda depois da subida)
CREATE TABLE IF NOT EXISTS tb_user_achievement_bkp_v21 AS TABLE tb_user_achievement;
CREATE TABLE IF NOT EXISTS tb_revoked_achievement_bkp_v21 AS TABLE tb_revoked_achievement;

-- 2. o nível de cada conquista, nulo em todas: até a reclassificação, tudo fica como antes
ALTER TABLE tb_user_achievement ADD COLUMN IF NOT EXISTS chapter_of bigint;
ALTER TABLE tb_user_achievement ADD COLUMN IF NOT EXISTS retired_at timestamp(6) with time zone;

-- 3. a revogação de uma era vai com a franquia dela; nula nas revogadas antes daqui (valem para todas)
ALTER TABLE tb_revoked_achievement ADD COLUMN IF NOT EXISTS franchise_tmdb_id bigint;

-- 4. a chave da conquista inclui a franquia: a mesma conta pode ter a era do mesmo ator em duas
-- franquias. Nas outras conquistas a franquia é nula (COALESCE 0) e a chave fica igual à de antes. O
-- índice novo é mais frouxo que a restrição antiga (tem uma coluna a mais), então todo dado que já
-- existe cabe nele. Primeiro o novo, depois sai a antiga, pelo que ela é (as três colunas) e não pelo
-- nome, que pode ser outro num banco criado antes do baseline.
CREATE UNIQUE INDEX IF NOT EXISTS ux_user_achievement_assunto
    ON tb_user_achievement (user_id, type, person_tmdb_id, COALESCE(franchise_tmdb_id, 0));
CREATE UNIQUE INDEX IF NOT EXISTS ux_revoked_achievement_assunto
    ON tb_revoked_achievement (user_id, type, person_tmdb_id, COALESCE(franchise_tmdb_id, 0));

DO $$
DECLARE
    antiga record;
BEGIN
    FOR antiga IN
        SELECT c.conname, c.conrelid::regclass AS tabela
        FROM pg_constraint c
        WHERE c.contype = 'u'
          AND c.conrelid IN ('tb_user_achievement'::regclass, 'tb_revoked_achievement'::regclass)
          AND (SELECT array_agg(a.attname::text ORDER BY a.attname::text)
               FROM unnest(c.conkey) AS k(attnum)
               JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = k.attnum)
              = ARRAY['person_tmdb_id', 'type', 'user_id']
    LOOP
        EXECUTE format('ALTER TABLE %s DROP CONSTRAINT %I', antiga.tabela, antiga.conname);
    END LOOP;
END $$;

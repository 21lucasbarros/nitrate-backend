-- Volta da V21 (hierarquia das conquistas). NÃO é migration: rodar à mão no SQL Editor do Neon, e só
-- depois de voltar a API para a versão anterior (senão a reclassificação da subida preenche as colunas
-- de novo, e a versão nova não sobe sem elas).
--
-- O que volta: as colunas novas saem e a restrição antiga volta. Nenhuma linha que já existia antes da
-- V21 perde nada: a V21 e a reclassificação só preenchem chapter_of e retired_at; achieved_at, os
-- avisos do sino e o resto nunca mudam. As conquistas concedidas depois do deploy continuam (a
-- relíquia do universo Invocação do Mal, chave 9000000012, aparece com o link para /movies na versão
-- anterior, que não conhece o universo).
--
-- O script se recusa a rodar se a chave antiga não comportar os dados: era do mesmo ator em duas
-- franquias para a mesma conta (só possível depois da V21). Nesse caso, decidir qual fica antes.
--
-- Alternativa completa: restaurar do branch do Neon criado antes do deploy, ou das cópias
-- tb_user_achievement_bkp_v21 e tb_revoked_achievement_bkp_v21 (o estado exato antes da V21).

BEGIN;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM tb_user_achievement GROUP BY user_id, type, person_tmdb_id HAVING count(*) > 1) THEN
        RAISE EXCEPTION 'tb_user_achievement tem conquistas repetidas na chave antiga (eras do mesmo ator em duas franquias)';
    END IF;
    IF EXISTS (SELECT 1 FROM tb_revoked_achievement GROUP BY user_id, type, person_tmdb_id HAVING count(*) > 1) THEN
        RAISE EXCEPTION 'tb_revoked_achievement tem revogações repetidas na chave antiga';
    END IF;
END $$;

ALTER TABLE tb_user_achievement
    ADD CONSTRAINT tb_user_achievement_user_id_type_person_tmdb_id_key UNIQUE (user_id, type, person_tmdb_id);
ALTER TABLE tb_revoked_achievement
    ADD CONSTRAINT tb_revoked_achievement_user_id_type_person_tmdb_id_key UNIQUE (user_id, type, person_tmdb_id);
DROP INDEX IF EXISTS ux_user_achievement_assunto;
DROP INDEX IF EXISTS ux_revoked_achievement_assunto;

ALTER TABLE tb_user_achievement DROP COLUMN IF EXISTS chapter_of;
ALTER TABLE tb_user_achievement DROP COLUMN IF EXISTS retired_at;
ALTER TABLE tb_revoked_achievement DROP COLUMN IF EXISTS franchise_tmdb_id;

-- a V21 sai do histórico: o Flyway da versão anterior não a conhece (e a nova a aplicaria de novo)
DELETE FROM flyway_schema_history WHERE version = '21';

COMMIT;

-- As cópias ficam para conferência. Apagar antes de aplicar a V21 de novo (o CREATE TABLE IF NOT EXISTS
-- dela manteria a cópia velha):
-- DROP TABLE tb_user_achievement_bkp_v21;
-- DROP TABLE tb_revoked_achievement_bkp_v21;

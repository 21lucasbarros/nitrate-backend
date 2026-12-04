-- O que o SchemaAdjustments fazia a cada subida, antes do Flyway: ajustes que o ddl-auto=update
-- não fazia (ele cria tabelas e colunas, mas nunca altera uma coluna existente).
-- Idempotente: em produção (marcada como versão 1 pelo baseline) parte disso já foi feito, e num
-- banco novo (criado pelo V1) quase nada se aplica.

-- tb_review.text era varchar(5000); reviews importadas do Letterboxd passam disso
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.columns
               WHERE table_schema = current_schema() AND table_name = 'tb_review'
                 AND column_name = 'text' AND data_type <> 'text') THEN
        ALTER TABLE tb_review ALTER COLUMN text TYPE text;
    END IF;
END $$;

-- tb_review tinha unique(user_id, movie_id); agora pode haver várias reviews do mesmo filme
-- (reassistidos). A tabela não tem outra restrição única, então saem todas
DO $$
DECLARE
    r record;
BEGIN
    FOR r IN SELECT conname FROM pg_constraint WHERE conrelid = 'tb_review'::regclass AND contype = 'u' LOOP
        EXECUTE format('ALTER TABLE tb_review DROP CONSTRAINT %I', r.conname);
    END LOOP;
END $$;

-- o nome de usuário aceita maiúsculas, mas "Ana" e "ana" não podem coexistir
CREATE UNIQUE INDEX IF NOT EXISTS ux_user_username_lower ON tb_user (lower(username));

-- notificações de "começou a seguir" não têm filme; listas aceitam séries (item sem filme)
ALTER TABLE tb_notification ALTER COLUMN movie_id DROP NOT NULL;
ALTER TABLE tb_movie_list_entry ALTER COLUMN movie_id DROP NOT NULL;

-- o Hibernate criava um check com os valores do enum de tipos de notificação e não o atualizava;
-- sem o check, tipos novos não são recusados pelo banco (a validação fica no código)
DO $$
DECLARE
    r record;
BEGIN
    FOR r IN SELECT conname FROM pg_constraint
             WHERE conrelid = 'tb_notification'::regclass AND contype = 'c'
               AND pg_get_constraintdef(oid) LIKE '%STREAMING%' LOOP
        EXECUTE format('ALTER TABLE tb_notification DROP CONSTRAINT %I', r.conname);
    END LOOP;
END $$;

-- a review em conjunto aceitava uma pessoa só (author_review_id único). Agora cada review pode ter
-- um convite por pessoa, e a review de quem convidou deixa de apontar para o convite
DO $$
DECLARE
    r record;
    removida boolean := false;
BEGIN
    IF to_regclass('tb_review_collaboration') IS NULL THEN
        RETURN;
    END IF;
    FOR r IN SELECT con.conname FROM pg_constraint con
             JOIN pg_attribute a ON a.attrelid = con.conrelid AND a.attnum = ANY (con.conkey)
             WHERE con.conrelid = to_regclass('tb_review_collaboration') AND con.contype = 'u'
             GROUP BY con.conname
             HAVING array_agg(a.attname::text) = ARRAY ['author_review_id'] LOOP
        EXECUTE format('ALTER TABLE tb_review_collaboration DROP CONSTRAINT %I', r.conname);
        removida := true;
    END LOOP;
    IF removida THEN
        UPDATE tb_review rv SET collaboration_id = NULL
        FROM tb_review_collaboration c
        WHERE c.author_review_id = rv.id AND rv.collaboration_id = c.id;
    END IF;
END $$;

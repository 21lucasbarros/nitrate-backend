-- Relíquias (as conquistas de franquia): a conta pode tirar todas do perfil de uma vez. Idempotente.

ALTER TABLE tb_user ADD COLUMN IF NOT EXISTS relics_hidden boolean NOT NULL DEFAULT false;

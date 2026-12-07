-- Aviso de conquista: o sino avisa quando a pessoa ganha uma conquista (filmografia completa, maior
-- fã ou relíquia). A notificação aponta para a conquista e some com ela. Idempotente.

ALTER TABLE tb_notification ADD COLUMN IF NOT EXISTS achievement_id bigint;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_notification_achievement') THEN
        ALTER TABLE tb_notification ADD CONSTRAINT fk_notification_achievement
            FOREIGN KEY (achievement_id) REFERENCES tb_user_achievement (id) ON DELETE CASCADE;
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_notification_achievement ON tb_notification (achievement_id);

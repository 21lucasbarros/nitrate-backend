-- Dispensar notificação: o X e o Limpar tudo do sino tiram o aviso da lista e do contador, mas a
-- linha fica (com dismissed_at preenchido) para o Radar de Estreias continuar sabendo que já avisou
-- daquela estreia e não avisar de novo. Idempotente.

ALTER TABLE tb_notification ADD COLUMN IF NOT EXISTS dismissed_at timestamp(6) with time zone;

-- E-mail da conta de sistema "nitrate" (dona das listas oficiais): de listas@nitrate.com.br para
-- nitrateapp@outlook.com. Se o endereço novo já for de outra conta, não troca (o e-mail é único) e a
-- conta segue reconhecida pelo antigo (NitrateAccountService.ehConta). Idempotente.

UPDATE tb_user
SET email = 'nitrateapp@outlook.com'
WHERE lower(username) = 'nitrate'
  AND lower(email) = 'listas@nitrate.com.br'
  AND NOT EXISTS (SELECT 1 FROM tb_user outro WHERE lower(outro.email) = 'nitrateapp@outlook.com');

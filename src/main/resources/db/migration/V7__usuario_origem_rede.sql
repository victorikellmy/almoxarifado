-- =============================================================================
-- V7 — Login pela rede da Fundacao (Active Directory FPTO.LOCAL)
--
--  usuario.origem diz de onde vem a senha:
--    LOCAL = senha propria do Almoxarifado (hash BCrypt em senha_hash);
--    REDE  = usuario e senha do AD; senha_hash guarda so o marcador "{rede}",
--            que nunca confere no login local.
--  Todos os cadastros existentes continuam LOCAL: passam para REDE sozinhos no
--  primeiro login pela rede ou quando o administrador mudar em Usuarios.
-- =============================================================================

ALTER TABLE usuario ADD COLUMN origem varchar(10) NOT NULL DEFAULT 'LOCAL';

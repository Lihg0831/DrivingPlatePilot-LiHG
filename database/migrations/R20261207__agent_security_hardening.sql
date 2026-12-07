-- Emergency rollback for V20261207__agent_security_hardening.sql (manual execution only).
ALTER TABLE `sys_user`
  DROP COLUMN `token_version`;

-- Rollback script paired with V20261235__saas_pkg6_scaling_lease_and_lifecycle.sql
-- Drops archive tables, lifecycle/lease indexes, and lease columns in strict reverse order.

DROP TABLE IF EXISTS `biz_chat_message_archive`;
DROP TABLE IF EXISTS `biz_ai_agent_run_archive`;

ALTER TABLE `sys_refresh_token`
  DROP INDEX `idx_refresh_revoked_time`;

ALTER TABLE `biz_chat_message`
  DROP INDEX `idx_chat_msg_create_time`;

ALTER TABLE `biz_alert_notification`
  DROP INDEX `idx_alert_status_time`;

ALTER TABLE `biz_ai_agent_run`
  DROP INDEX `idx_ai_agent_run_lifecycle`,
  DROP INDEX `idx_ai_agent_run_lease`,
  DROP COLUMN `lease_expires_at`,
  DROP COLUMN `lease_heartbeat_at`,
  DROP COLUMN `lease_owner`;

-- Rollback script paired with V20261236__feat01_sms_otp_and_notify.sql
-- Drops phone index, sms_enabled column, and sys_sms_send_log table in strict reverse order.

DROP INDEX `idx_sys_user_phone` ON `sys_user`;

ALTER TABLE `biz_external_reminder_pref`
  DROP COLUMN `sms_enabled`;

DROP TABLE IF EXISTS `sys_sms_send_log`;

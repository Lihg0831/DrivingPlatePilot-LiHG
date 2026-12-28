-- Rollback script paired with V20261230__saas_pkg1_security_audit_and_onboarding.sql
-- Reverses all tables, indexes, and columns introduced by V20261230 in reverse order.

DROP TABLE IF EXISTS `biz_content_report`;

ALTER TABLE `biz_review`
  DROP COLUMN `hidden`;

DROP TABLE IF EXISTS `sys_audit_log`;

ALTER TABLE `biz_enrollment`
  DROP INDEX `idx_enrollment_id_card_hash`,
  DROP COLUMN `id_card_masked`,
  DROP COLUMN `id_card_hash`,
  DROP COLUMN `id_card_cipher`;

ALTER TABLE `sys_student`
  DROP INDEX `idx_student_id_card_hash`,
  DROP COLUMN `id_card_masked`,
  DROP COLUMN `id_card_hash`,
  DROP COLUMN `id_card_cipher`;

DROP TABLE IF EXISTS `sys_refresh_token`;

DROP TABLE IF EXISTS `sys_school_invite_code`;

ALTER TABLE `sys_coach`
  DROP COLUMN `invited_by_code`,
  DROP COLUMN `audited_at`,
  DROP COLUMN `audited_by`,
  DROP COLUMN `audit_remark`,
  DROP COLUMN `audit_status`;

ALTER TABLE `sys_school`
  DROP COLUMN `audited_at`,
  DROP COLUMN `audited_by`,
  DROP COLUMN `audit_remark`,
  DROP COLUMN `audit_status`;

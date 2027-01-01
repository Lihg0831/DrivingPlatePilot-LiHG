-- Rollback script paired with V20261233__saas_pkg4_multi_license_sim_mobile_pwa.sql
-- Reverses biz_question indexes/columns first (DROP INDEX before DROP COLUMN), then drops all 4 new tables in reverse order.

ALTER TABLE `biz_question`
  DROP INDEX `idx_question_region`,
  DROP INDEX `idx_question_subject_topic`,
  DROP COLUMN `special_topic`,
  DROP COLUMN `region_code`,
  DROP COLUMN `license_types`;

DROP TABLE IF EXISTS `biz_external_reminder_log`;
DROP TABLE IF EXISTS `biz_external_reminder_pref`;
DROP TABLE IF EXISTS `biz_study_checkin`;
DROP TABLE IF EXISTS `biz_practice_progress`;

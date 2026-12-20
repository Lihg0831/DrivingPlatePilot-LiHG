-- Emergency rollback for V20261220__exam_result_and_alert_notifications.sql (manual execution only).

DROP TABLE IF EXISTS `sys_alert_preference`;
DROP TABLE IF EXISTS `biz_alert_notification`;

ALTER TABLE `biz_exam_registration`
  DROP INDEX `idx_exam_reg_school_student_subj`,
  DROP COLUMN `exam_score`;

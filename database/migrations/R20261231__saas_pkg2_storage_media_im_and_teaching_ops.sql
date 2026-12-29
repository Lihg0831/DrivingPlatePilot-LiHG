-- Rollback script paired with V20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql
-- Reverses all columns, indexes (DROP INDEX before DROP COLUMN), and tables in reverse order.
-- Never touches biz_review.uk_student_user.

ALTER TABLE `biz_review`
  DROP COLUMN `school_reply_at`,
  DROP COLUMN `school_reply_by`,
  DROP COLUMN `school_reply`;

ALTER TABLE `biz_appointment`
  DROP INDEX `idx_appt_vehicle_range`,
  DROP INDEX `idx_appt_student_range`,
  DROP INDEX `idx_appt_coach_range`,
  DROP COLUMN `vehicle_id`,
  DROP COLUMN `appointment_end_time`,
  DROP COLUMN `duration_minutes`;

ALTER TABLE `sys_student`
  DROP INDEX `idx_student_permit_expire`,
  DROP COLUMN `withdrawn_at`,
  DROP COLUMN `withdraw_status`,
  DROP COLUMN `learning_permit_expire_date`,
  DROP COLUMN `learning_permit_issue_date`;

ALTER TABLE `sys_coach`
  DROP COLUMN `license_attachment_file_id`;

ALTER TABLE `sys_school`
  DROP COLUMN `strict_hours_enforcement`,
  DROP COLUMN `min_hours_subject3`,
  DROP COLUMN `min_hours_subject2`,
  DROP COLUMN `license_attachment_file_id`;

DROP TABLE IF EXISTS `biz_review_appeal`;

DROP TABLE IF EXISTS `biz_stage_review`;

DROP TABLE IF EXISTS `biz_student_transfer_request`;

DROP TABLE IF EXISTS `biz_vehicle`;

DROP TABLE IF EXISTS `biz_coach_leave`;

DROP TABLE IF EXISTS `biz_coach_schedule`;

DROP TABLE IF EXISTS `sys_media_file`;

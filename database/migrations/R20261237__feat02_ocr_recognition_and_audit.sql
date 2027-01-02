-- Rollback script paired with V20261237__feat02_ocr_recognition_and_audit.sql
-- Drops added OCR columns and biz_ocr_task_log in strict reverse order.

ALTER TABLE `sys_coach`
  DROP COLUMN `ocr_task_id`;

ALTER TABLE `sys_school`
  DROP COLUMN `ocr_task_id`;

ALTER TABLE `biz_enrollment`
  DROP COLUMN `ocr_task_id`,
  DROP COLUMN `medical_cert_file_id`,
  DROP COLUMN `id_card_file_id`;

DROP TABLE IF EXISTS `biz_ocr_task_log`;

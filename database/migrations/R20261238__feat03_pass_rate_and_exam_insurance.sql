-- Rollback script paired with V20261238__feat03_pass_rate_and_exam_insurance.sql
-- Reverses biz_tuition_order & biz_training_package columns first, then drops the 3 new tables in reverse order.

ALTER TABLE `biz_tuition_order`
  DROP COLUMN `insurance_policy_id`,
  DROP COLUMN `insurance_selected`;

ALTER TABLE `biz_training_package`
  DROP COLUMN `insurance_coverage_cents`,
  DROP COLUMN `insurance_premium_cents`,
  DROP COLUMN `insurance_optional`;

DROP TABLE IF EXISTS `biz_insurance_claim`;
DROP TABLE IF EXISTS `biz_insurance_policy`;
DROP TABLE IF EXISTS `biz_pass_rate_snapshot`;

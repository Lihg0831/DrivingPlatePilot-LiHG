-- Rollback script paired with V20261232__saas_pkg3_packages_billing_and_alipay.sql
-- Reverses biz_enrollment index/columns first (DROP INDEX before DROP COLUMN), then drops all 8 tables in reverse order.

ALTER TABLE `biz_enrollment`
  DROP INDEX `idx_enrollment_order`,
  DROP COLUMN `package_name`,
  DROP COLUMN `order_id`;

DROP TABLE IF EXISTS `biz_school_ledger`;
DROP TABLE IF EXISTS `biz_refund_request`;
DROP TABLE IF EXISTS `biz_training_agreement`;
DROP TABLE IF EXISTS `biz_payment_transaction`;
DROP TABLE IF EXISTS `biz_tuition_bill`;
DROP TABLE IF EXISTS `biz_tuition_order`;
DROP TABLE IF EXISTS `biz_agreement_template`;
DROP TABLE IF EXISTS `biz_training_package`;

-- Rollback script paired with V20261239__feat04_pipl_compliance_center.sql
-- Drops the 4 PIPL compliance center tables in reverse creation order.

DROP TABLE IF EXISTS `biz_data_export_task`;
DROP TABLE IF EXISTS `biz_account_deletion_request`;
DROP TABLE IF EXISTS `sys_user_consent_log`;
DROP TABLE IF EXISTS `sys_legal_document`;

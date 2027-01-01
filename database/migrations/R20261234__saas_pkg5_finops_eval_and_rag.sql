-- Rollback script paired with V20261234__saas_pkg5_finops_eval_and_rag.sql
-- Drops all 5 new tables in reverse order.

DROP TABLE IF EXISTS `biz_ai_eval_case_result`;
DROP TABLE IF EXISTS `biz_ai_eval_run`;
DROP TABLE IF EXISTS `biz_ai_usage_ledger`;
DROP TABLE IF EXISTS `sys_ai_model_pricing`;
DROP TABLE IF EXISTS `sys_ai_finops_config`;

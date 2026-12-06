-- Emergency rollback for V20261124__agent_model_config.sql (SPEC-01 §9.3).
-- Only execute before production runs reference model revisions and with written approval;
-- in production prefer disabling AI_AGENT_MODEL_CONFIG_ENABLED.

ALTER TABLE `biz_ai_agent_run`
  DROP COLUMN `model_config_source`,
  DROP COLUMN `model_base_url`,
  DROP COLUMN `model_name`,
  DROP COLUMN `model_role_revision`,
  DROP COLUMN `model_global_revision`,
  DROP COLUMN `model_scope_code`;

DROP TABLE IF EXISTS `sys_agent_model_config`;

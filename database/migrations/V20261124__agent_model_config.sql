-- SPEC-01 T1-1 (FR-01-01, FR-01-02, FR-01-04, FR-01-08, NFR-01-07):
-- 1) Immutable versioned model configuration table for the four role agents (GLOBAL + STUDENT/COACH/SCHOOL/ADMIN).
-- 2) Additive-only model pinning and audit columns on biz_ai_agent_run (never stores API keys; historical rows stay NULL).

CREATE TABLE IF NOT EXISTS `sys_agent_model_config` (
  `id` bigint UNSIGNED NOT NULL AUTO_INCREMENT,
  `scope_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `revision` int UNSIGNED NOT NULL,
  `provider_type` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `base_url` varchar(512) NULL,
  `model_name` varchar(128) NULL,
  `api_key_ciphertext` text NULL,
  `api_key_nonce` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `api_key_fingerprint` char(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `api_key_bound_origin` varchar(255) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `key_version` smallint UNSIGNED NOT NULL DEFAULT 1,
  `use_config` tinyint(1) NOT NULL DEFAULT 1,
  `change_note` varchar(255) NULL,
  `created_by` bigint UNSIGNED NOT NULL,
  `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_model_scope_revision` (`scope_code`, `revision`),
  KEY `idx_agent_model_scope_latest` (`scope_code`, `revision` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='四角色 Agent 模型配置不可变修订';

ALTER TABLE `biz_ai_agent_run`
  ADD COLUMN `model_scope_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NULL
    COMMENT '本次运行的角色模型作用域' AFTER `graph_id`,
  ADD COLUMN `model_global_revision` int UNSIGNED NULL
    COMMENT '全局配置修订，环境回退时为空' AFTER `model_scope_code`,
  ADD COLUMN `model_role_revision` int UNSIGNED NULL
    COMMENT '角色覆盖修订，无覆盖时为空' AFTER `model_global_revision`,
  ADD COLUMN `model_name` varchar(128) NULL
    COMMENT '本次运行模型名' AFTER `model_role_revision`,
  ADD COLUMN `model_base_url` varchar(512) NULL
    COMMENT '本次运行模型地址，仅审计展示' AFTER `model_name`,
  ADD COLUMN `model_config_source` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NULL
    COMMENT 'ENV/GLOBAL/ROLE' AFTER `model_base_url`;

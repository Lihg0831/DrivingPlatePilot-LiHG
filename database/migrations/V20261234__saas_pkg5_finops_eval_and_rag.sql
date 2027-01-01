-- 商用 SaaS 演进包 5：AI FinOps 成本治理与分级路由、管理员黄金评测竞技场、Qdrant 向量库配套账本与评测表。
-- 严格 Additive-Only，仅新建 5 张表，全部采用 ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci，零外键约束、零 INSERT INTO、零触碰 biz_review。

-- 1. 全平台 AI FinOps 全局路由与预算配置表
CREATE TABLE IF NOT EXISTS `sys_ai_finops_config` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `config_key` varchar(32) NOT NULL DEFAULT 'GLOBAL' COMMENT '配置键（固定GLOBAL单例）',
  `tiering_enabled` tinyint(1) NOT NULL DEFAULT 1 COMMENT '自动分级模型路由开关：0关闭(一键回退) 1开启',
  `gemini_only_guard` tinyint(1) NOT NULL DEFAULT 1 COMMENT '仅限Gemini模型族防切换守卫：0关闭 1开启',
  `light_model_name` varchar(128) NOT NULL DEFAULT 'gemini-2.5-flash-lite' COMMENT '轻量层级默认模型名',
  `standard_model_name` varchar(128) NOT NULL DEFAULT 'gemini-2.5-flash' COMMENT '标准层级默认模型名',
  `flagship_model_name` varchar(128) NOT NULL DEFAULT 'gemini-2.5-pro' COMMENT '旗舰层级默认模型名',
  `daily_budget_yuan` decimal(12,4) NOT NULL DEFAULT 50.0000 COMMENT '全平台每日预算上限(元)，<=0表示不限',
  `monthly_budget_yuan` decimal(12,4) NOT NULL DEFAULT 1000.0000 COMMENT '全平台每月预算上限(元)，<=0表示不限',
  `soft_warn_ratio` decimal(5,4) NOT NULL DEFAULT 0.8000 COMMENT '软预警比例(0.1000~0.9900)',
  `hard_circuit_enabled` tinyint(1) NOT NULL DEFAULT 1 COMMENT '硬阈值熔断开关：0仅告警 1触发降级熔断',
  `updated_by` bigint NULL DEFAULT NULL COMMENT '最后更新管理员ID',
  `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_finops_config_key` (`config_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI FinOps 全局分级路由与预算策略';

-- 2. 可配置模型单价表
CREATE TABLE IF NOT EXISTS `sys_ai_model_pricing` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `model_pattern` varchar(128) NOT NULL COMMENT '模型名精确或前缀匹配模式(如gemini-2.5-flash/default)',
  `display_name` varchar(128) NOT NULL COMMENT '展示名称',
  `tier_level` varchar(16) NOT NULL DEFAULT 'STANDARD' COMMENT '分级：LIGHT/STANDARD/FLAGSHIP/EMBEDDING',
  `input_price_per_1m` decimal(12,4) NOT NULL DEFAULT 0.0000 COMMENT '每百万输入Token单价(元)',
  `output_price_per_1m` decimal(12,4) NOT NULL DEFAULT 0.0000 COMMENT '每百万输出Token单价(元)',
  `cached_input_price_per_1m` decimal(12,4) NOT NULL DEFAULT 0.0000 COMMENT '每百万缓存输入Token单价(元)',
  `currency` varchar(8) NOT NULL DEFAULT 'CNY' COMMENT '币种',
  `enabled` tinyint(1) NOT NULL DEFAULT 1 COMMENT '是否启用：0停用 1启用',
  `remark` varchar(255) NULL DEFAULT NULL COMMENT '备注',
  `updated_by` bigint NULL DEFAULT NULL COMMENT '最后更新管理员ID',
  `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_finops_pricing_pattern` (`model_pattern`),
  KEY `idx_finops_pricing_tier` (`tier_level`, `enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 模型 Token 分级单价表';

-- 3. 全平台分角色/分模块 Token 与成本账本表
CREATE TABLE IF NOT EXISTS `biz_ai_usage_ledger` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `ledger_date` date NOT NULL COMMENT '统计自然日(Asia/Shanghai)',
  `user_id` bigint NULL DEFAULT NULL COMMENT '触发用户ID，游客或系统任务可空',
  `role_code` varchar(24) NOT NULL COMMENT '角色编码：GUEST/STUDENT/COACH/SCHOOL/ADMIN/SYSTEM',
  `school_id` bigint NULL DEFAULT NULL COMMENT '所属驾校ID',
  `feature_code` varchar(48) NOT NULL COMMENT '功能模块编码',
  `run_id` bigint NULL DEFAULT NULL COMMENT '关联biz_ai_agent_run.id（如有）',
  `provider_type` varchar(32) NOT NULL DEFAULT 'OPENAI_COMPATIBLE' COMMENT '协议类型',
  `model_name` varchar(128) NOT NULL COMMENT '实际调用模型名',
  `tier_level` varchar(16) NOT NULL DEFAULT 'STANDARD' COMMENT '命中分级：LIGHT/STANDARD/FLAGSHIP/EMBEDDING/CUSTOM',
  `routed_by_tiering` tinyint(1) NOT NULL DEFAULT 0 COMMENT '是否发生自动分级路由：0否 1是',
  `input_tokens` bigint NOT NULL DEFAULT 0 COMMENT '输入Token数',
  `output_tokens` bigint NOT NULL DEFAULT 0 COMMENT '输出Token数',
  `cached_tokens` bigint NULL DEFAULT NULL COMMENT '缓存命中Token数(不可用为NULL)',
  `usage_source` varchar(16) NOT NULL DEFAULT 'ESTIMATE' COMMENT 'Token口径：PROVIDER/ESTIMATE/MIXED',
  `estimated_cost_yuan` decimal(14,6) NOT NULL DEFAULT 0.000000 COMMENT '估算费用(元)',
  `budget_blocked` tinyint(1) NOT NULL DEFAULT 0 COMMENT '是否被预算硬熔断拦截：0否 1是',
  `duration_ms` bigint NULL DEFAULT NULL COMMENT '调用耗时(ms)',
  `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_finops_ledger_date_role` (`ledger_date`, `role_code`, `feature_code`),
  KEY `idx_finops_ledger_feature_date` (`feature_code`, `ledger_date`),
  KEY `idx_finops_ledger_run` (`run_id`),
  KEY `idx_finops_ledger_create` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI FinOps 分角色分模块 Token 消费账本';

-- 4. 黄金评测竞技场运行记录表
CREATE TABLE IF NOT EXISTS `biz_ai_eval_run` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `title` varchar(128) NOT NULL COMMENT '评测任务标题',
  `dataset_version` varchar(32) NOT NULL DEFAULT 'v1' COMMENT '黄金集版本',
  `filter_role` varchar(16) NOT NULL DEFAULT 'ALL' COMMENT '筛选角色：ALL/STUDENT/COACH/SCHOOL/ADMIN',
  `sample_size` int NOT NULL DEFAULT 104 COMMENT '每组抽样或全量条数',
  `execution_mode` varchar(24) NOT NULL DEFAULT 'DETERMINISTIC_SIM' COMMENT '执行模式：DETERMINISTIC_SIM/LIVE_GEMINI',
  `baseline_label` varchar(64) NOT NULL COMMENT '基准组标签',
  `baseline_orchestration` varchar(24) NOT NULL DEFAULT 'l2' COMMENT '基准组编排：l2/supervisor',
  `baseline_model_name` varchar(128) NULL DEFAULT NULL COMMENT '基准组指定模型',
  `baseline_tiering_enabled` tinyint(1) NOT NULL DEFAULT 0 COMMENT '基准组是否开启分级路由',
  `candidate_label` varchar(64) NULL DEFAULT NULL COMMENT '对比组标签(单组评测时可空)',
  `candidate_orchestration` varchar(24) NULL DEFAULT NULL COMMENT '对比组编排：l2/supervisor',
  `candidate_model_name` varchar(128) NULL DEFAULT NULL COMMENT '对比组指定模型',
  `candidate_tiering_enabled` tinyint(1) NULL DEFAULT NULL COMMENT '对比组是否开启分级路由',
  `status` varchar(24) NOT NULL DEFAULT 'PENDING' COMMENT '状态：PENDING/RUNNING/SUCCEEDED/FAILED',
  `total_cases` int NOT NULL DEFAULT 0 COMMENT '总待评测任务条数(双组时为2倍样本数)',
  `completed_cases` int NOT NULL DEFAULT 0 COMMENT '已完成条数',
  `baseline_summary_json` mediumtext NULL COMMENT '基准组四象限与质量汇总JSON',
  `candidate_summary_json` mediumtext NULL COMMENT '对比组四象限与质量汇总JSON',
  `error_message` varchar(512) NULL DEFAULT NULL COMMENT '脱敏失败摘要',
  `created_by` bigint NOT NULL COMMENT '触发管理员ID',
  `started_at` datetime(3) NULL DEFAULT NULL COMMENT '开始时间',
  `completed_at` datetime(3) NULL DEFAULT NULL COMMENT '完成时间',
  `duration_ms` bigint NULL DEFAULT NULL COMMENT '总耗时(ms)',
  `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_eval_run_status_time` (`status`, `create_time` DESC),
  KEY `idx_eval_run_creator` (`created_by`, `create_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='管理员黄金评测竞技场运行记录';

-- 5. 黄金评测竞技场单条明细结果表
CREATE TABLE IF NOT EXISTS `biz_ai_eval_case_result` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `eval_run_id` bigint NOT NULL COMMENT '所属评测运行ID',
  `arm_code` varchar(16) NOT NULL COMMENT '组别：BASELINE/CANDIDATE',
  `case_id` varchar(64) NOT NULL COMMENT '黄金用例ID',
  `role_code` varchar(16) NOT NULL COMMENT '用例角色',
  `category` varchar(24) NOT NULL COMMENT '场景类别',
  `status` varchar(24) NOT NULL COMMENT '执行状态',
  `passed` tinyint(1) NOT NULL DEFAULT 0 COMMENT '是否通过：0否 1是',
  `degraded` tinyint(1) NOT NULL DEFAULT 0 COMMENT '是否发生降级：0否 1是',
  `duration_ms` bigint NOT NULL DEFAULT 0 COMMENT '耗时(ms)',
  `input_tokens` bigint NOT NULL DEFAULT 0 COMMENT '输入Token',
  `output_tokens` bigint NOT NULL DEFAULT 0 COMMENT '输出Token',
  `usage_source` varchar(16) NULL DEFAULT NULL COMMENT 'PROVIDER/ESTIMATE/MIXED',
  `estimated_cost_yuan` decimal(14,6) NOT NULL DEFAULT 0.000000 COMMENT '估算成本(元)',
  `failure_reasons_json` text NULL COMMENT '脱敏失败原因数组JSON',
  `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_eval_case_run_arm` (`eval_run_id`, `arm_code`, `passed`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='黄金评测竞技场用例明细结果';

-- Package 4 (#9): Additive AI triage metadata columns & cluster index on biz_platform_feedback.
-- All columns are nullable so historical rows remain 100% backward compatible.

ALTER TABLE `biz_platform_feedback`
  ADD COLUMN `ai_sentiment` varchar(16) NULL DEFAULT NULL COMMENT 'AI分诊情绪：POSITIVE/NEUTRAL/FRUSTRATED/ANGRY' AFTER `context_snapshot_json`,
  ADD COLUMN `ai_urgency` varchar(16) NULL DEFAULT NULL COMMENT 'AI评估真实紧急度：LOW/MEDIUM/HIGH/CRITICAL' AFTER `ai_sentiment`,
  ADD COLUMN `ai_cluster_key` varchar(64) NULL DEFAULT NULL COMMENT 'AI共性主题聚类键（规范闭集 分类:归因）' AFTER `ai_urgency`,
  ADD COLUMN `ai_summary` varchar(200) NULL DEFAULT NULL COMMENT 'AI一句话核心诉求摘要（已脱敏）' AFTER `ai_cluster_key`,
  ADD COLUMN `ai_triage_source` varchar(16) NULL DEFAULT NULL COMMENT 'AI分诊来源：RULE/LLM' AFTER `ai_summary`,
  ADD COLUMN `ai_triaged_at` datetime NULL DEFAULT NULL COMMENT 'AI最近分诊时间' AFTER `ai_triage_source`,
  ADD KEY `idx_fb_ai_cluster` (`ai_cluster_key`, `status`, `create_time`);

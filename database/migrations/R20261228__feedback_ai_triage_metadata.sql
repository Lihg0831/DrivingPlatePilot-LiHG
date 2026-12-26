-- Rollback script paired with V20261228__feedback_ai_triage_metadata.sql

ALTER TABLE `biz_platform_feedback`
  DROP INDEX `idx_fb_ai_cluster`,
  DROP COLUMN `ai_triaged_at`,
  DROP COLUMN `ai_triage_source`,
  DROP COLUMN `ai_summary`,
  DROP COLUMN `ai_cluster_key`,
  DROP COLUMN `ai_urgency`,
  DROP COLUMN `ai_sentiment`;

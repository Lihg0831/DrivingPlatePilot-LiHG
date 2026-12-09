-- Emergency rollback for V20261208__agent_run_metrics.sql (manual execution only).
ALTER TABLE `biz_ai_agent_run`
  DROP COLUMN `degraded_reason_code`,
  DROP COLUMN `usage_source`,
  DROP COLUMN `cached_tokens`,
  DROP COLUMN `output_tokens`,
  DROP COLUMN `input_tokens`,
  DROP COLUMN `tool_calls`,
  DROP COLUMN `llm_calls`,
  DROP COLUMN `first_feedback_ms`,
  DROP COLUMN `queue_wait_ms`,
  DROP COLUMN `queued_at`;

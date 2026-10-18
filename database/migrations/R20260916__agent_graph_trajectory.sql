-- Rollback for V20260916__agent_graph_trajectory.sql.
--
-- This rollback removes ONLY what that migration added: the new index and the two new columns.
-- `tool_trace_json` is deliberately untouched — it predates this migration and is still read by the
-- compatibility history path.
DROP INDEX idx_ai_agent_run_owner_stale ON biz_ai_agent_run;
ALTER TABLE `biz_ai_agent_run` DROP COLUMN `trajectory_json`;
ALTER TABLE `biz_ai_agent_run` DROP COLUMN `graph_id`;

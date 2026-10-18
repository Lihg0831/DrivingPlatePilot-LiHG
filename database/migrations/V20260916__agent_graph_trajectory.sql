-- Task 12: persist the graph identity and the redacted graph trajectory next to the legacy tool trace.
--
-- Additive only. `tool_trace_json` stays exactly as it is: it is still the compatibility summary that
-- older history callers read, while `trajectory_json` carries the full but redacted event array the
-- graph recorder produced (design §11.1). The new column uses the same `mediumtext` dialect as its
-- sibling payload columns (`request_json`, `tool_trace_json`, `sources_json`); this schema stores
-- every JSON payload as text and has no `json`-typed column anywhere, so `mediumtext` is the dialect
-- match rather than a narrowing choice.
ALTER TABLE `biz_ai_agent_run`
  ADD COLUMN `graph_id` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NULL
    COMMENT '服务端选定的图 ID；历史行保持 NULL' AFTER `agent_type`,
  ADD COLUMN `trajectory_json` mediumtext NULL
    COMMENT '脱敏后的图轨迹事件数组；历史行保持 NULL' AFTER `tool_trace_json`;

-- Stale recovery: `AiAgentRunService.recoverStale` filters owner + role + status + expires_at.
-- The pre-existing `idx_ai_agent_run_stale (status, expires_at)` has no owner prefix, so an
-- owner-scoped recovery would scan every tenant's expired RUNNING rows; this index adds it.
CREATE INDEX idx_ai_agent_run_owner_stale ON biz_ai_agent_run (user_id, role_code, status, expires_at);

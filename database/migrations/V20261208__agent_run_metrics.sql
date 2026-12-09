-- SPEC-03 T3-1 (FR-03-01, FR-03-02, FR-03-03, AC-03-01, AC-03-09):
-- Additive-only observability metrics columns on biz_ai_agent_run.
-- Historical rows keep NULL (UI displays "未知", never fabricated as 0).
ALTER TABLE `biz_ai_agent_run`
  ADD COLUMN `queued_at` datetime(3) NULL
    COMMENT '进入异步队列的时间；同步运行或历史行可空' AFTER `started_at`,
  ADD COLUMN `queue_wait_ms` bigint NULL
    COMMENT '异步排队等待耗时（毫秒）；同步运行或历史行可空' AFTER `queued_at`,
  ADD COLUMN `first_feedback_ms` bigint NULL
    COMMENT '首次可见反馈耗时（毫秒）；非流式或历史行可空' AFTER `queue_wait_ms`,
  ADD COLUMN `llm_calls` int NULL
    COMMENT '模型调用总次数；历史行可空' AFTER `first_feedback_ms`,
  ADD COLUMN `tool_calls` int NULL
    COMMENT '工具调用总次数；历史行可空' AFTER `llm_calls`,
  ADD COLUMN `input_tokens` bigint NULL
    COMMENT '输入 Token 合计；历史行可空' AFTER `tool_calls`,
  ADD COLUMN `output_tokens` bigint NULL
    COMMENT '输出 Token 合计；历史行可空' AFTER `input_tokens`,
  ADD COLUMN `cached_tokens` bigint NULL
    COMMENT '缓存命中 Token 合计；Provider 未提供或历史行保持 NULL' AFTER `output_tokens`,
  ADD COLUMN `usage_source` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NULL
    COMMENT 'Token 来源口径：PROVIDER/ESTIMATE/MIXED；历史行可空' AFTER `cached_tokens`,
  ADD COLUMN `degraded_reason_code` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NULL
    COMMENT '稳定降级原因码；未降级或历史行可空' AFTER `usage_source`;

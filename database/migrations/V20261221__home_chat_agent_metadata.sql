-- Additive migration for Homepage Read-Only Chat Agent metadata on biz_ai_message
-- Paired rollback: R20261221__home_chat_agent_metadata.sql

ALTER TABLE `biz_ai_message`
  ADD COLUMN `data_sources_json` text NULL COMMENT '本轮只读工具引用的中文数据来源标签 JSON 数组' AFTER `sources_json`,
  ADD COLUMN `suggestions_json` text NULL COMMENT '本轮动态生成的推荐追问 JSON 数组' AFTER `data_sources_json`;

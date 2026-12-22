-- Rollback for V20261221__home_chat_agent_metadata.sql
-- Drops only the two nullable additive metadata columns on biz_ai_message.

ALTER TABLE `biz_ai_message`
  DROP COLUMN `suggestions_json`,
  DROP COLUMN `data_sources_json`;

-- Rollback for V20261223__knowledge_base_v2.sql
-- Removes only the objects and columns introduced by V20261223.

DROP TABLE IF EXISTS `biz_knowledge_chunk`;
DROP TABLE IF EXISTS `biz_knowledge_document`;
DROP TABLE IF EXISTS `biz_rag_question_index_map`;

ALTER TABLE `sys_ai_rag_index_state`
  DROP COLUMN `pending_sync_count`,
  DROP COLUMN `deleted_count`,
  DROP COLUMN `skipped_count`,
  DROP COLUMN `processed_count`;

-- Rollback removes only the operational status snapshot. Milvus vectors and
-- business data are intentionally retained.
DROP TABLE IF EXISTS `sys_ai_rag_index_state`;

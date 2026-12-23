-- Additive migration for AI Knowledge Base P0 + P1 v2:
-- 1) biz_rag_question_index_map: per-question SHA-256 hash & dirty tracking for true incremental sync
-- 2) biz_knowledge_document: uploaded general document metadata (PDF/MD/TXT/DOCX)
-- 3) biz_knowledge_chunk: parsed & chunked text segments for preview and re-indexing
-- 4) sys_ai_rag_index_state: additive progress & delta columns (processed/skipped/deleted/pending_sync)
-- Paired rollback: R20261223__knowledge_base_v2.sql

CREATE TABLE IF NOT EXISTS `biz_rag_question_index_map` (
  `question_id` bigint NOT NULL,
  `subject` tinyint NOT NULL COMMENT '1科目一 4科目四',
  `vector_id` varchar(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `content_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `dirty` tinyint(1) NOT NULL DEFAULT 0 COMMENT '1表示题库已编辑待重新向量化',
  `indexed_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`question_id`),
  KEY `idx_rqim_subject` (`subject`),
  KEY `idx_rqim_dirty` (`dirty`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='AI知识库题库向量映射与内容指纹';

CREATE TABLE IF NOT EXISTS `biz_knowledge_document` (
  `id` bigint UNSIGNED NOT NULL AUTO_INCREMENT,
  `title` varchar(200) NOT NULL COMMENT '文档标题',
  `file_name` varchar(255) NOT NULL COMMENT '原始文件名',
  `file_type` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'PDF/MD/TXT/DOCX',
  `file_size` bigint UNSIGNED NOT NULL DEFAULT 0 COMMENT '原始文件字节数',
  `file_sha256` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '文件内容指纹',
  `category` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'GENERAL' COMMENT 'TRAFFIC_LAW/SUBJECT2/SUBJECT3/EXAM_GUIDE/SCHOOL_POLICY/GENERAL',
  `subject` tinyint NOT NULL DEFAULT 0 COMMENT '0通用 1科一 2科二 3科三 4科四',
  `chunk_size` int NOT NULL DEFAULT 800,
  `chunk_overlap` int NOT NULL DEFAULT 100,
  `chunk_count` int NOT NULL DEFAULT 0,
  `indexed_chunk_count` int NOT NULL DEFAULT 0,
  `status` varchar(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'UPLOADED' COMMENT 'UPLOADED/INDEXING/INDEXED/PARTIAL/FAILED',
  `enabled` tinyint(1) NOT NULL DEFAULT 1 COMMENT '1参与检索 0停用',
  `last_error` varchar(512) NULL,
  `uploaded_by` bigint UNSIGNED NOT NULL,
  `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_kb_doc_status_enabled` (`enabled`, `status`),
  KEY `idx_kb_doc_cat_subj` (`category`, `subject`),
  KEY `idx_kb_doc_sha256` (`file_sha256`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='AI知识库通用上传文档元数据';

CREATE TABLE IF NOT EXISTS `biz_knowledge_chunk` (
  `id` bigint UNSIGNED NOT NULL AUTO_INCREMENT,
  `doc_id` bigint UNSIGNED NOT NULL,
  `chunk_index` int NOT NULL,
  `vector_id` varchar(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `heading` varchar(255) NULL COMMENT '章节标题或页码标记',
  `content` mediumtext NOT NULL,
  `char_count` int NOT NULL DEFAULT 0,
  `content_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `indexed` tinyint(1) NOT NULL DEFAULT 0,
  `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kb_chunk_doc_idx` (`doc_id`, `chunk_index`),
  KEY `idx_kb_chunk_doc` (`doc_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='AI知识库通用文档切片';

ALTER TABLE `sys_ai_rag_index_state`
  ADD COLUMN `processed_count` int NOT NULL DEFAULT 0 COMMENT '当前/最近任务已处理源题数' AFTER `source_count`,
  ADD COLUMN `skipped_count` int NOT NULL DEFAULT 0 COMMENT '增量同步跳过未变更题数' AFTER `indexed_count`,
  ADD COLUMN `deleted_count` int NOT NULL DEFAULT 0 COMMENT '清理已删除题目的向量数' AFTER `skipped_count`,
  ADD COLUMN `pending_sync_count` int NOT NULL DEFAULT 0 COMMENT '最近统计待同步题数' AFTER `deleted_count`;

-- Persist the latest RAG index run across application restarts.
CREATE TABLE IF NOT EXISTS `sys_ai_rag_index_state` (
    `id` tinyint unsigned NOT NULL,
    `collection_name` varchar(128) NOT NULL,
    `status` varchar(16) NOT NULL,
    `running` tinyint(1) NOT NULL DEFAULT 0,
    `last_subject` tinyint NULL,
    `last_rebuild` tinyint(1) NOT NULL DEFAULT 0,
    `source_count` int NOT NULL DEFAULT 0,
    `indexed_count` int NOT NULL DEFAULT 0,
    `failed_count` int NOT NULL DEFAULT 0,
    `duration_ms` bigint NOT NULL DEFAULT 0,
    `first_failure` varchar(512) NULL,
    `last_started_at` datetime(3) NULL,
    `last_completed_at` datetime(3) NULL,
    `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    CONSTRAINT `ck_ai_rag_index_state_singleton` CHECK (`id` = 1),
    KEY `idx_ai_rag_state_collection` (`collection_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='RAG 索引最新状态';

INSERT INTO `sys_ai_rag_index_state` (`id`, `collection_name`, `status`)
VALUES (1, 'ydt_driving_knowledge', 'IDLE')
ON DUPLICATE KEY UPDATE `collection_name` = VALUES(`collection_name`);

SHOW INDEX FROM `sys_ai_rag_index_state` WHERE Key_name = 'idx_ai_rag_state_collection';

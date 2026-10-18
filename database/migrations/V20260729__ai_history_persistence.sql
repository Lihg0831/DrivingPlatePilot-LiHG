-- Persist authenticated AI conversations, messages, and structured Agent runs.
CREATE TABLE IF NOT EXISTS `biz_ai_conversation` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `user_id` bigint NOT NULL,
    `role_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `title` varchar(128) NOT NULL DEFAULT '新对话',
    `message_count` int NOT NULL DEFAULT 0,
    `last_message_at` datetime(3) NULL,
    `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_ai_conversation_owner_recent` (`user_id`, `role_code`, `update_time`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='登录用户 AI 会话';

CREATE TABLE IF NOT EXISTS `biz_ai_message` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `conversation_id` bigint NOT NULL,
    `user_id` bigint NOT NULL,
    `role_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `message_role` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `content` mediumtext NOT NULL,
    `model` varchar(128) NULL,
    `sources_json` mediumtext NULL,
    `request_id` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    `status` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'COMPLETED',
    `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_ai_message_owner_page` (`conversation_id`, `user_id`, `role_code`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='登录用户 AI 消息';

CREATE TABLE IF NOT EXISTS `biz_ai_agent_run` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `user_id` bigint NOT NULL,
    `role_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `agent_type` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `title` varchar(128) NOT NULL,
    `request_json` mediumtext NOT NULL,
    `result_json` longtext NULL,
    `tool_trace_json` mediumtext NULL,
    `status` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `degraded` tinyint(1) NOT NULL DEFAULT 0,
    `summary` varchar(512) NULL,
    `error_type` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    `error_message` varchar(512) NULL,
    `started_at` datetime(3) NOT NULL,
    `expires_at` datetime(3) NOT NULL,
    `completed_at` datetime(3) NULL,
    `duration_ms` bigint NOT NULL DEFAULT 0,
    `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_ai_agent_run_owner_recent` (`user_id`, `role_code`, `agent_type`, `create_time`, `id`),
    KEY `idx_ai_agent_run_stale` (`status`, `expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='结构化 Agent 运行记录';

SHOW INDEX FROM `biz_ai_conversation` WHERE Key_name = 'idx_ai_conversation_owner_recent';
SHOW INDEX FROM `biz_ai_message` WHERE Key_name = 'idx_ai_message_owner_page';
SHOW INDEX FROM `biz_ai_agent_run` WHERE Key_name IN ('idx_ai_agent_run_owner_recent', 'idx_ai_agent_run_stale');

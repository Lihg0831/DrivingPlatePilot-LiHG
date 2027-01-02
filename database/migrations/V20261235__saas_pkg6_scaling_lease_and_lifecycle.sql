-- 商用 SaaS 演进包 6：多实例水平扩展分布式租约、高频表生命周期索引与冷数据归档表。
-- 严格 Additive-Only、零 INSERT INTO、零外键约束、零触碰 biz_review、所有新表 utf8mb4_unicode_ci。

-- 1. biz_ai_agent_run 增加分布式执行租约字段与租约/生命周期索引
ALTER TABLE `biz_ai_agent_run`
  ADD COLUMN `lease_owner` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NULL
    COMMENT '分布式执行节点租约持有者标识；单机或历史行为NULL' AFTER `expires_at`,
  ADD COLUMN `lease_heartbeat_at` datetime(3) NULL
    COMMENT '分布式执行节点最近续约心跳时间' AFTER `lease_owner`,
  ADD COLUMN `lease_expires_at` datetime(3) NULL
    COMMENT '分布式执行节点租约到期时间' AFTER `lease_heartbeat_at`,
  ADD INDEX `idx_ai_agent_run_lease` (`status`, `lease_expires_at`),
  ADD INDEX `idx_ai_agent_run_lifecycle` (`status`, `create_time`, `id`);

-- 2. biz_alert_notification 增加全局状态-时间批量清理索引
ALTER TABLE `biz_alert_notification`
  ADD INDEX `idx_alert_status_time` (`status`, `create_time`, `id`);

-- 3. biz_chat_message 增加全局创建时间冷归档扫描索引
ALTER TABLE `biz_chat_message`
  ADD INDEX `idx_chat_msg_create_time` (`create_time`, `id`);

-- 4. sys_refresh_token 增加已吊销令牌批量清理索引（配合既有 idx_refresh_expires 避免 OR 扫表）
ALTER TABLE `sys_refresh_token`
  ADD INDEX `idx_refresh_revoked_time` (`revoked`, `create_time`, `id`);

-- 5. Agent 运行记录冷数据归档表
CREATE TABLE IF NOT EXISTS `biz_ai_agent_run_archive` (
  `source_id` bigint NOT NULL COMMENT '原 biz_ai_agent_run.id 主键',
  `user_id` bigint NOT NULL,
  `role_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `agent_type` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `graph_id` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `model_scope_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `model_global_revision` int UNSIGNED NULL,
  `model_role_revision` int UNSIGNED NULL,
  `model_name` varchar(128) NULL,
  `model_base_url` varchar(512) NULL,
  `model_config_source` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `title` varchar(128) NOT NULL,
  `request_json` mediumtext NOT NULL,
  `result_json` longtext NULL,
  `tool_trace_json` mediumtext NULL,
  `trajectory_json` mediumtext NULL,
  `status` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `degraded` tinyint(1) NOT NULL DEFAULT 0,
  `summary` varchar(512) NULL,
  `error_type` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `error_message` varchar(512) NULL,
  `started_at` datetime(3) NOT NULL,
  `queued_at` datetime(3) NULL,
  `queue_wait_ms` bigint NULL,
  `first_feedback_ms` bigint NULL,
  `llm_calls` int NULL,
  `tool_calls` int NULL,
  `input_tokens` bigint NULL,
  `output_tokens` bigint NULL,
  `cached_tokens` bigint NULL,
  `usage_source` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `degraded_reason_code` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `expires_at` datetime(3) NOT NULL,
  `lease_owner` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `lease_heartbeat_at` datetime(3) NULL,
  `lease_expires_at` datetime(3) NULL,
  `completed_at` datetime(3) NULL,
  `duration_ms` bigint NOT NULL DEFAULT 0,
  `create_time` datetime(3) NOT NULL,
  `update_time` datetime(3) NOT NULL,
  `archived_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '归档时间',
  PRIMARY KEY (`source_id`),
  KEY `idx_agent_archive_owner` (`user_id`, `role_code`, `create_time`),
  KEY `idx_agent_archive_at` (`archived_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='结构化 Agent 运行历史冷归档表';

-- 6. 聊天消息冷数据归档表
CREATE TABLE IF NOT EXISTS `biz_chat_message_archive` (
  `source_id` bigint NOT NULL COMMENT '原 biz_chat_message.id 主键',
  `conversation_id` bigint NOT NULL COMMENT '所属会话ID',
  `client_msg_id` varchar(64) NOT NULL COMMENT '客户端幂等UUID',
  `sender_identity_type` varchar(16) NOT NULL COMMENT 'USER/GUEST/SYSTEM',
  `sender_user_id` bigint NULL DEFAULT NULL COMMENT '发送人 sys_user.id',
  `sender_guest_session_id` bigint NULL DEFAULT NULL COMMENT '发送人游客会话ID',
  `sender_role` varchar(32) NOT NULL COMMENT '发送时角色快照',
  `sender_name_snapshot` varchar(64) NOT NULL COMMENT '发送时脱敏显示名快照',
  `msg_type` varchar(32) NOT NULL COMMENT '消息类型',
  `content` text NULL COMMENT '消息正文',
  `payload_json` json NULL COMMENT '表情包或业务卡片载荷',
  `reply_to_msg_id` bigint NULL DEFAULT NULL COMMENT '被引用消息ID',
  `reply_snapshot_json` json NULL COMMENT '引用快照 JSON',
  `mention_user_ids_json` json NULL COMMENT '群聊 @ userId 数组',
  `mention_all` tinyint NOT NULL DEFAULT 0 COMMENT '是否 @所有人',
  `is_pinned_essence` tinyint NOT NULL DEFAULT 0 COMMENT '是否为群精华置顶消息',
  `pinned_essence_by` bigint NULL DEFAULT NULL COMMENT '设精华操作人',
  `pinned_essence_at` datetime NULL DEFAULT NULL COMMENT '设精华时间',
  `recalled` tinyint NOT NULL DEFAULT 0 COMMENT '是否已撤回',
  `recalled_at` datetime NULL DEFAULT NULL COMMENT '撤回时间',
  `create_time` datetime NOT NULL COMMENT '原发送时间',
  `archived_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '归档时间',
  PRIMARY KEY (`source_id`),
  KEY `idx_chat_archive_conv` (`conversation_id`, `source_id`),
  KEY `idx_chat_archive_at` (`archived_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='实时聊天消息冷归档表';

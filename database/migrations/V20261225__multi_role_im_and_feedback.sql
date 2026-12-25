-- Multi-role WeChat-style IM, fixed business groups, pinned group essence & platform personalized feedback
-- Additive-only migration (7 new tables, utf8mb4_unicode_ci for full 4-byte Unicode Emoji support).

CREATE TABLE IF NOT EXISTS `biz_chat_guest_session` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '游客会话主键',
  `token_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'SHA-256(guestToken) 十六进制',
  `display_name` varchar(32) NOT NULL COMMENT '脱敏展示名（如 访客#8A2F）',
  `client_ip_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NULL DEFAULT NULL COMMENT '脱敏IP哈希（频控审计）',
  `claimed_user_id` bigint NULL DEFAULT NULL COMMENT '登录认领后的 sys_user.id',
  `claimed_at` datetime NULL DEFAULT NULL COMMENT '认领时间',
  `last_active_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '最近活跃时间',
  `expire_time` datetime NOT NULL COMMENT '过期时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_guest_token_hash` (`token_hash`),
  KEY `idx_guest_claimed_user` (`claimed_user_id`),
  KEY `idx_guest_expire` (`expire_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='游客匿名咨询会话';

CREATE TABLE IF NOT EXISTS `biz_chat_conversation` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '会话主键',
  `conv_type` varchar(32) NOT NULL COMMENT 'DIRECT/GUEST_INQUIRY/SCHOOL_COACH_GROUP/COACH_STUDENT_GROUP',
  `relation_key` varchar(96) NOT NULL COMMENT '唯一关系键防重复建会话',
  `title` varchar(128) NULL DEFAULT NULL COMMENT '群聊名称（1v1 动态按对方展示）',
  `school_id` bigint NULL DEFAULT NULL COMMENT '所属驾校ID',
  `coach_id` bigint NULL DEFAULT NULL COMMENT '教练群对应 sys_coach.id',
  `status` varchar(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/READ_ONLY/CLOSED',
  `announcement` varchar(512) NULL DEFAULT NULL COMMENT '群置顶公告正文',
  `announcement_updated_by` bigint NULL DEFAULT NULL COMMENT '公告更新人 sys_user.id',
  `announcement_updated_at` datetime NULL DEFAULT NULL COMMENT '公告更新时间',
  `last_msg_id` bigint NULL DEFAULT NULL COMMENT '最新消息ID',
  `last_msg_preview` varchar(160) NULL DEFAULT NULL COMMENT '最新消息预览（按码点截断）',
  `last_msg_time` datetime NULL DEFAULT NULL COMMENT '最新消息时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_chat_conv_relation` (`relation_key`),
  KEY `idx_chat_conv_school` (`school_id`, `conv_type`),
  KEY `idx_chat_conv_last_time` (`last_msg_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='多角色实时聊天会话';

CREATE TABLE IF NOT EXISTS `biz_chat_participant` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '参与人主键',
  `conversation_id` bigint NOT NULL COMMENT '所属会话ID',
  `identity_type` varchar(16) NOT NULL COMMENT 'USER/GUEST',
  `user_id` bigint NOT NULL DEFAULT 0 COMMENT 'USER 为 sys_user.id，GUEST 为 0',
  `guest_session_id` bigint NOT NULL DEFAULT 0 COMMENT 'GUEST 为 biz_chat_guest_session.id，USER 为 0',
  `role_code` varchar(32) NOT NULL COMMENT 'GUEST/STUDENT/COACH/SCHOOL/ADMIN',
  `member_role` varchar(16) NOT NULL DEFAULT 'MEMBER' COMMENT 'OWNER/MEMBER',
  `membership_status` varchar(24) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/READ_ONLY_LEFT',
  `joined_at_msg_id` bigint NOT NULL DEFAULT 0 COMMENT '纯微信入群可见起始水位（仅看 id > joined_at_msg_id 普通群消息）',
  `left_at_msg_id` bigint NULL DEFAULT NULL COMMENT '退群只读上限水位（仅看 id <= left_at_msg_id）',
  `unread_count` int NOT NULL DEFAULT 0 COMMENT '未读消息数',
  `mention_unread_count` int NOT NULL DEFAULT 0 COMMENT '未读 @我 / @所有人 计数',
  `last_read_msg_id` bigint NOT NULL DEFAULT 0 COMMENT '本人已读最大消息ID',
  `pinned` tinyint NOT NULL DEFAULT 0 COMMENT '是否置顶（0/1）',
  `muted` tinyint NOT NULL DEFAULT 0 COMMENT '是否免打扰（0/1）',
  `joined_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '加入时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_chat_part_conv_identity` (`conversation_id`, `identity_type`, `user_id`, `guest_session_id`),
  KEY `idx_chat_part_user` (`identity_type`, `user_id`, `membership_status`),
  KEY `idx_chat_part_guest` (`identity_type`, `guest_session_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='聊天会话参与人状态';

CREATE TABLE IF NOT EXISTS `biz_chat_message` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '消息自增主键（天然有序序号）',
  `conversation_id` bigint NOT NULL COMMENT '所属会话ID',
  `client_msg_id` varchar(64) NOT NULL COMMENT '客户端幂等UUID',
  `sender_identity_type` varchar(16) NOT NULL COMMENT 'USER/GUEST/SYSTEM',
  `sender_user_id` bigint NULL DEFAULT NULL COMMENT '发送人 sys_user.id',
  `sender_guest_session_id` bigint NULL DEFAULT NULL COMMENT '发送人游客会话ID',
  `sender_role` varchar(32) NOT NULL COMMENT '发送时角色快照',
  `sender_name_snapshot` varchar(64) NOT NULL COMMENT '发送时脱敏显示名快照',
  `msg_type` varchar(32) NOT NULL COMMENT 'TEXT/STICKER/CARD_SCHOOL_INQUIRY/CARD_WRONG_QUESTION/CARD_APPOINTMENT/CARD_ENROLL_INVITE/SYSTEM_TIP',
  `content` text NULL COMMENT '消息正文（utf8mb4 原生支持 Emoji）',
  `payload_json` json NULL COMMENT '表情包或业务卡片载荷',
  `reply_to_msg_id` bigint NULL DEFAULT NULL COMMENT '被引用的同会话消息ID',
  `reply_snapshot_json` json NULL COMMENT '引用快照 JSON',
  `mention_user_ids_json` json NULL COMMENT '群聊 @ 的 userId JSON 数组',
  `mention_all` tinyint NOT NULL DEFAULT 0 COMMENT '是否 @所有人（仅群主）',
  `is_pinned_essence` tinyint NOT NULL DEFAULT 0 COMMENT '是否为群精华置顶消息（0/1）',
  `pinned_essence_by` bigint NULL DEFAULT NULL COMMENT '设精华操作人 sys_user.id',
  `pinned_essence_at` datetime NULL DEFAULT NULL COMMENT '设精华时间',
  `recalled` tinyint NOT NULL DEFAULT 0 COMMENT '是否已撤回（0/1）',
  `recalled_at` datetime NULL DEFAULT NULL COMMENT '撤回时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发送时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_chat_msg_client_id` (`conversation_id`, `client_msg_id`),
  KEY `idx_chat_msg_conv_id` (`conversation_id`, `id`),
  KEY `idx_chat_msg_reply` (`reply_to_msg_id`),
  KEY `idx_chat_msg_conv_essence` (`conversation_id`, `is_pinned_essence`, `pinned_essence_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='实时聊天消息明细';

CREATE TABLE IF NOT EXISTS `biz_chat_message_reaction` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '表态主键',
  `conversation_id` bigint NOT NULL COMMENT '所属会话ID',
  `message_id` bigint NOT NULL COMMENT '消息ID',
  `identity_type` varchar(16) NOT NULL COMMENT 'USER/GUEST',
  `user_id` bigint NOT NULL DEFAULT 0 COMMENT '登录用户ID',
  `guest_session_id` bigint NOT NULL DEFAULT 0 COMMENT '游客会话ID',
  `emoji_code` varchar(16) NOT NULL COMMENT '白名单表态 Emoji',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '表态时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_chat_reaction_unique` (`message_id`, `identity_type`, `user_id`, `guest_session_id`, `emoji_code`),
  KEY `idx_chat_reaction_conv_msg` (`conversation_id`, `message_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='消息气泡快捷表情表态';

CREATE TABLE IF NOT EXISTS `biz_platform_feedback` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '平台反馈单主键',
  `submitter_user_id` bigint NOT NULL COMMENT '提交人 sys_user.id',
  `submitter_role` varchar(32) NOT NULL COMMENT 'STUDENT/COACH/SCHOOL',
  `school_id` bigint NULL DEFAULT NULL COMMENT '所属驾校ID（可空）',
  `category` varchar(48) NOT NULL COMMENT '角色定制反馈分类码',
  `urgency` varchar(16) NOT NULL DEFAULT 'NORMAL' COMMENT 'INFO/NORMAL/URGENT',
  `title` varchar(128) NOT NULL COMMENT '反馈标题',
  `content` text NOT NULL COMMENT '反馈正文',
  `context_snapshot_json` json NULL COMMENT '服务端脱敏身份画像快照',
  `status` varchar(24) NOT NULL DEFAULT 'SUBMITTED' COMMENT 'SUBMITTED/IN_PROGRESS/REPLIED/RESOLVED',
  `unread_by_admin` tinyint NOT NULL DEFAULT 1 COMMENT '管理员是否未读（0/1）',
  `unread_by_submitter` tinyint NOT NULL DEFAULT 0 COMMENT '提交人是否未读官方回复（0/1）',
  `latest_reply_preview` varchar(160) NULL DEFAULT NULL COMMENT '最新回复预览',
  `latest_reply_at` datetime NULL DEFAULT NULL COMMENT '最新回复时间',
  `resolved_at` datetime NULL DEFAULT NULL COMMENT '解决时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_fb_submitter_time` (`submitter_user_id`, `update_time`),
  KEY `idx_fb_admin_status_urgency` (`status`, `urgency`, `update_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='平台个人化通知反馈主表';

CREATE TABLE IF NOT EXISTS `biz_platform_feedback_reply` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '回复流水主键',
  `feedback_id` bigint NOT NULL COMMENT '关联反馈ID',
  `sender_user_id` bigint NOT NULL COMMENT '发送人 sys_user.id',
  `sender_role` varchar(32) NOT NULL COMMENT 'ADMIN/STUDENT/COACH/SCHOOL',
  `sender_name_snapshot` varchar(64) NOT NULL COMMENT '发送人脱敏展示名',
  `content` text NOT NULL COMMENT '回复或补充说明正文',
  `status_after` varchar(24) NOT NULL COMMENT '本次操作后状态',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_fb_reply_feedback` (`feedback_id`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='平台反馈官方回复与补充说明流';

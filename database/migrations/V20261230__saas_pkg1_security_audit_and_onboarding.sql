-- 商用 SaaS 演进包 1：驾校/教练入驻审核与邀请码、Refresh Token 轮换、身份证 AES-GCM 密文与盲索引、
-- 通用操作审计日志与内容举报屏蔽（严格 Additive-Only，历史 NULL 审核列视为 APPROVED）。

-- 1. 驾校入驻审核字段（§3.1）
ALTER TABLE `sys_school`
  ADD COLUMN `audit_status` varchar(24) NULL DEFAULT NULL COMMENT '入驻审核状态：PENDING_REVIEW/APPROVED/REJECTED，历史NULL视为APPROVED' AFTER `status`,
  ADD COLUMN `audit_remark` varchar(255) NULL DEFAULT NULL COMMENT '审核备注或驳回原因' AFTER `audit_status`,
  ADD COLUMN `audited_by` bigint NULL DEFAULT NULL COMMENT '审核管理员userId' AFTER `audit_remark`,
  ADD COLUMN `audited_at` datetime NULL DEFAULT NULL COMMENT '审核时间' AFTER `audited_by`;

-- 2. 教练入驻审核与邀请码追溯字段（§3.1）
ALTER TABLE `sys_coach`
  ADD COLUMN `audit_status` varchar(24) NULL DEFAULT NULL COMMENT '入驻审核状态：PENDING_REVIEW/APPROVED/REJECTED，历史NULL视为APPROVED' AFTER `intro`,
  ADD COLUMN `audit_remark` varchar(255) NULL DEFAULT NULL COMMENT '审核备注或驳回原因' AFTER `audit_status`,
  ADD COLUMN `audited_by` bigint NULL DEFAULT NULL COMMENT '审核人userId' AFTER `audit_remark`,
  ADD COLUMN `audited_at` datetime NULL DEFAULT NULL COMMENT '审核时间' AFTER `audited_by`,
  ADD COLUMN `invited_by_code` varchar(32) NULL DEFAULT NULL COMMENT '注册时使用的驾校邀请码' AFTER `audited_at`;

-- 3. 驾校教练邀请码表（§3.1）
CREATE TABLE IF NOT EXISTS `sys_school_invite_code` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `school_id` bigint NOT NULL COMMENT '所属驾校ID',
  `code` varchar(32) NOT NULL COMMENT '邀请码（无歧义大写字母+数字）',
  `max_uses` int NOT NULL DEFAULT 20 COMMENT '最大可用次数',
  `used_count` int NOT NULL DEFAULT 0 COMMENT '已使用次数',
  `expires_at` datetime NULL DEFAULT NULL COMMENT '过期时间（NULL表示永不过期）',
  `status` tinyint NOT NULL DEFAULT 1 COMMENT '1有效 0已作废',
  `created_by` bigint NOT NULL COMMENT '创建人userId',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_invite_code` (`code`),
  KEY `idx_school_status` (`school_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='驾校教练邀请码';

-- 4. Refresh Token 轮换与重放检测表（§4.1）
CREATE TABLE IF NOT EXISTS `sys_refresh_token` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `user_id` bigint NOT NULL COMMENT '用户sys_user.id',
  `family_id` char(36) NOT NULL COMMENT '同一次登录的轮换家族ID',
  `token_hash` char(64) NOT NULL COMMENT 'Opaque 32字节随机串SHA-256十六进制',
  `expires_at` datetime NOT NULL COMMENT '过期时间',
  `revoked` tinyint NOT NULL DEFAULT 0 COMMENT '0有效 1已吊销或已轮换',
  `replaced_by_hash` char(64) NULL DEFAULT NULL COMMENT '轮换后的新token_hash',
  `client_ip` varchar(64) NULL DEFAULT NULL COMMENT '客户端IP',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_refresh_token_hash` (`token_hash`),
  KEY `idx_refresh_user_family` (`user_id`, `family_id`),
  KEY `idx_refresh_expires` (`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='Refresh Token轮换与重放检测表';

-- 5. 学员与招生线索身份证密文、盲索引与脱敏展示列（§5.1）
ALTER TABLE `sys_student`
  ADD COLUMN `id_card_cipher` varchar(255) NULL DEFAULT NULL COMMENT 'AES-256-GCM 密文（ENC:v1:<iv>:<cipher>）' AFTER `id_card_no`,
  ADD COLUMN `id_card_hash` char(64) NULL DEFAULT NULL COMMENT 'HMAC-SHA256 盲索引（供精确查重）' AFTER `id_card_cipher`,
  ADD COLUMN `id_card_masked` varchar(32) NULL DEFAULT NULL COMMENT '脱敏展示串（前4后4规则，如 1101**********123X）' AFTER `id_card_hash`,
  ADD KEY `idx_student_id_card_hash` (`id_card_hash`);

ALTER TABLE `biz_enrollment`
  ADD COLUMN `id_card_cipher` varchar(255) NULL DEFAULT NULL COMMENT 'AES-256-GCM 密文（ENC:v1:<iv>:<cipher>）' AFTER `id_card`,
  ADD COLUMN `id_card_hash` char(64) NULL DEFAULT NULL COMMENT 'HMAC-SHA256 盲索引（供精确查重）' AFTER `id_card_cipher`,
  ADD COLUMN `id_card_masked` varchar(32) NULL DEFAULT NULL COMMENT '脱敏展示串（前4后4规则，如 1101**********123X）' AFTER `id_card_hash`,
  ADD KEY `idx_enrollment_id_card_hash` (`id_card_hash`);

-- 6. 通用操作审计日志表（§5.2）
CREATE TABLE IF NOT EXISTS `sys_audit_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `operator_user_id` bigint NULL DEFAULT NULL COMMENT '操作人sys_user.id',
  `operator_username` varchar(64) NULL DEFAULT NULL COMMENT '操作人用户名',
  `operator_role` varchar(32) NULL DEFAULT NULL COMMENT '操作人角色',
  `operator_school_id` bigint NULL DEFAULT NULL COMMENT '操作人所属驾校ID',
  `module` varchar(32) NOT NULL COMMENT '模块：AUTH/SCHOOL/USER/EXAM/QUESTION/MODEL_CONFIG/REPORT/MODERATION',
  `action` varchar(64) NOT NULL COMMENT '操作动作标识',
  `resource_type` varchar(32) NULL DEFAULT NULL COMMENT '资源类型',
  `resource_id` varchar(64) NULL DEFAULT NULL COMMENT '资源ID',
  `summary` varchar(512) NULL DEFAULT NULL COMMENT '脱敏后的操作摘要',
  `result` varchar(16) NOT NULL COMMENT 'SUCCESS/FAILED',
  `error_message` varchar(255) NULL DEFAULT NULL COMMENT '脱敏后的失败信息',
  `client_ip` varchar(64) NULL DEFAULT NULL COMMENT '客户端IP',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_audit_time` (`create_time` DESC),
  KEY `idx_audit_module_action` (`module`, `action`, `create_time` DESC),
  KEY `idx_audit_operator` (`operator_user_id`, `create_time` DESC),
  KEY `idx_audit_school` (`operator_school_id`, `create_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='通用敏感操作审计日志';

-- 7. 评价违规屏蔽列与内容举报处置表（§5.3）
ALTER TABLE `biz_review`
  ADD COLUMN `hidden` tinyint NOT NULL DEFAULT 0 COMMENT '是否因违规被管理员屏蔽（0正常 1已屏蔽）' AFTER `content`;

CREATE TABLE IF NOT EXISTS `biz_content_report` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `reporter_user_id` bigint NOT NULL COMMENT '举报人sys_user.id',
  `target_type` varchar(24) NOT NULL COMMENT 'REVIEW/CHAT_MESSAGE',
  `target_id` bigint NOT NULL COMMENT '被举报评价ID或IM消息ID',
  `target_school_id` bigint NULL DEFAULT NULL COMMENT '被举报内容所属驾校ID',
  `reason_code` varchar(32) NOT NULL COMMENT 'FRAUD_SOLICITATION/ABUSE/SPAM/FALSE_INFO/OTHER',
  `detail` varchar(512) NULL DEFAULT NULL COMMENT '举报补充说明',
  `content_snapshot` text NULL COMMENT '举报时留证的内容原文快照',
  `status` varchar(24) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RESOLVED_HIDDEN/REJECTED',
  `handler_user_id` bigint NULL DEFAULT NULL COMMENT '处置管理员userId',
  `handle_remark` varchar(255) NULL DEFAULT NULL COMMENT '处置说明',
  `handled_at` datetime NULL DEFAULT NULL COMMENT '处置时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_report_status_time` (`status`, `create_time` DESC),
  KEY `idx_report_target` (`target_type`, `target_id`),
  KEY `idx_report_school` (`target_school_id`, `create_time` DESC),
  KEY `idx_report_reporter` (`reporter_user_id`, `create_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户内容举报与管理员违规处置表';

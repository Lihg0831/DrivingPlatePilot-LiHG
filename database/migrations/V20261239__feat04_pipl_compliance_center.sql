-- FEAT-04：PIPL 合规中心（版本化法律文档、Append-Only 同意流水、账号注销冷静期、个人数据导出任务）。
-- 严格 Additive-Only、零 INSERT INTO、零外键约束、零触碰 biz_review、新表全部 utf8mb4_unicode_ci。

-- 1. 版本化法律文档表
CREATE TABLE IF NOT EXISTS `sys_legal_document` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `doc_type` varchar(32) NOT NULL COMMENT '文档类型：PRIVACY_POLICY/TERMS_OF_SERVICE/THIRD_PARTY_SHARING',
  `version` varchar(32) NOT NULL COMMENT '版本号（如 v1.0、v2.0）',
  `title` varchar(128) NOT NULL COMMENT '文档标题',
  `content_md` mediumtext NOT NULL COMMENT 'Markdown 正文内容',
  `is_major` tinyint NOT NULL DEFAULT 1 COMMENT '是否重大变更需重新同意：0否 1是',
  `is_current` tinyint NOT NULL DEFAULT 0 COMMENT '是否当前生效版本：0否 1是（同 doc_type 至多 1 份为 1）',
  `effective_at` datetime NOT NULL COMMENT '生效时间',
  `created_by` bigint NOT NULL COMMENT '发布管理员 userId',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_legal_type_ver` (`doc_type`, `version`),
  KEY `idx_legal_current` (`doc_type`, `is_current`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PIPL合规中心-版本化法律协议文档';

-- 2. 用户同意/撤回流水表（Append-Only 不可篡改）
CREATE TABLE IF NOT EXISTS `sys_user_consent_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `user_id` bigint NOT NULL COMMENT '用户ID（sys_user.id）',
  `doc_type` varchar(32) NOT NULL COMMENT '文档类型',
  `version` varchar(32) NOT NULL COMMENT '同意或撤回的版本号',
  `action` varchar(16) NOT NULL COMMENT '动作：ACCEPT/WITHDRAW',
  `ip_hash` char(64) NULL DEFAULT NULL COMMENT '客户端IP单向哈希',
  `ua_summary` varchar(255) NULL DEFAULT NULL COMMENT 'User-Agent 脱敏摘要',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '操作时间',
  PRIMARY KEY (`id`),
  KEY `idx_consent_user_doc` (`user_id`, `doc_type`, `created_at` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PIPL合规中心-用户协议同意流水';

-- 3. 账号注销申请与7天冷静期表
CREATE TABLE IF NOT EXISTS `biz_account_deletion_request` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `user_id` bigint NOT NULL COMMENT '申请注销用户ID（sys_user.id）',
  `status` varchar(24) NOT NULL COMMENT '状态：PENDING_COOLDOWN/CANCELLED/COMPLETED',
  `cooldown_until` datetime NOT NULL COMMENT '冷静期截止时间（默认申请时间+7天）',
  `reason` varchar(255) NULL DEFAULT NULL COMMENT '注销原因（脱敏）',
  `verified_by_channel` varchar(24) NOT NULL COMMENT '二次核验通道：SMS_OTP/EMAIL_OTP',
  `executed_at` datetime NULL DEFAULT NULL COMMENT '实际执行不可逆匿名化擦除时间',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_del_user_status` (`user_id`, `status`),
  KEY `idx_del_cooldown` (`status`, `cooldown_until`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PIPL合规中心-账号注销申请与冷静期';

-- 4. 个人数据脱敏导出任务表
CREATE TABLE IF NOT EXISTS `biz_data_export_task` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `user_id` bigint NOT NULL COMMENT '用户ID（sys_user.id）',
  `status` varchar(24) NOT NULL COMMENT '状态：PENDING/READY/FAILED/EXPIRED',
  `media_file_id` bigint NULL DEFAULT NULL COMMENT '导出ZIP对应 sys_media_file.id',
  `expires_at` datetime NULL DEFAULT NULL COMMENT '下载链接过期时间（24h）',
  `error_message` varchar(255) NULL DEFAULT NULL COMMENT '失败原因摘要',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `completed_at` datetime NULL DEFAULT NULL COMMENT '完成时间',
  PRIMARY KEY (`id`),
  KEY `idx_export_user_time` (`user_id`, `created_at` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PIPL合规中心-个人数据脱敏导出任务';

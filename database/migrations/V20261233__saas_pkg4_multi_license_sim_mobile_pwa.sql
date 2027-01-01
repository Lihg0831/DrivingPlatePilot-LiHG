-- 商用 SaaS 演进包 4：多车型与地区题库、顺序断点续刷/背题/听题进度、每日打卡热力图、站外邮件/Webhook提醒订阅与幂等投递日志。
-- 严格 Additive-Only，4 张新表全部采用 ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci，零外键约束。
-- 严禁向 biz_question 插入任何数据行，历史 NULL 语义完全向后兼容（license_types=NULL 视为 C1,C2；region_code=NULL 视为全国通用）。

-- 1. biz_question 加性列与索引（§2.1）
ALTER TABLE `biz_question`
  ADD COLUMN `license_types` varchar(64) NULL DEFAULT NULL COMMENT '适用准驾车型逗号分隔(C1,C2,A,B,D,E,F)；NULL视为通用C1,C2' AFTER `chapter`,
  ADD COLUMN `region_code` varchar(32) NULL DEFAULT NULL COMMENT '适用地区编码(如HB/BJ/SH/GD)；NULL表示全国通用' AFTER `license_types`,
  ADD COLUMN `special_topic` varchar(32) NULL DEFAULT NULL COMMENT '专项标识：TRAFFIC_SIGN交通标志/POLICE_GESTURE交警手势' AFTER `region_code`,
  ADD KEY `idx_question_subject_topic` (`subject`, `special_topic`),
  ADD KEY `idx_question_region` (`region_code`);

-- 2. 顺序断点续刷 / 背题 / 听题进度表（§2.2）
CREATE TABLE IF NOT EXISTS `biz_practice_progress` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `subject` tinyint NOT NULL COMMENT '1科目一 4科目四',
  `license_type` varchar(16) NOT NULL DEFAULT 'C1' COMMENT '准驾车型(C1/C2/A/B/D/E/F)',
  `region_code` varchar(32) NOT NULL DEFAULT 'ALL' COMMENT '地区编码(ALL/HB/BJ等)',
  `special_topic` varchar(32) NOT NULL DEFAULT 'ALL' COMMENT '专项标识(ALL/TRAFFIC_SIGN/POLICE_GESTURE)',
  `practice_mode` varchar(24) NOT NULL DEFAULT 'SEQUENTIAL' COMMENT '练习模式(SEQUENTIAL/RECITE/AUDIO)',
  `last_question_id` bigint NULL DEFAULT NULL COMMENT '最后作答题目ID',
  `last_index` int NOT NULL DEFAULT 0 COMMENT '当前断点下标(0-based)',
  `total_count` int NOT NULL DEFAULT 0 COMMENT '范围总题数',
  `answered_count` int NOT NULL DEFAULT 0 COMMENT '累计已答题数',
  `correct_count` int NOT NULL DEFAULT 0 COMMENT '累计答对题数',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_progress_user_scope` (`user_id`, `subject`, `license_type`, `region_code`, `special_topic`, `practice_mode`),
  KEY `idx_progress_user_updated` (`user_id`, `update_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='刷题顺序断点与进度';

-- 3. 每日学习打卡与热力图统计表（§2.2）
CREATE TABLE IF NOT EXISTS `biz_study_checkin` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `checkin_date` date NOT NULL COMMENT '打卡日期',
  `questions_count` int NOT NULL DEFAULT 0 COMMENT '当日刷题数',
  `correct_count` int NOT NULL DEFAULT 0 COMMENT '当日答对题数',
  `study_minutes` int NOT NULL DEFAULT 0 COMMENT '当日学习分钟数',
  `audio_minutes` int NOT NULL DEFAULT 0 COMMENT '当日听题分钟数',
  `sim_count` int NOT NULL DEFAULT 0 COMMENT '当日科二模拟次数',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_checkin_user_date` (`user_id`, `checkin_date`),
  KEY `idx_checkin_date` (`checkin_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='每日学习打卡与热力图统计';

-- 4. 用户站外邮件/Webhook提醒订阅配置表（§2.2）
CREATE TABLE IF NOT EXISTS `biz_external_reminder_pref` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `email_enabled` tinyint NOT NULL DEFAULT 1 COMMENT '是否开启邮件提醒：0否 1是',
  `email_address` varchar(128) NULL DEFAULT NULL COMMENT '自定义接收邮箱',
  `webhook_enabled` tinyint NOT NULL DEFAULT 0 COMMENT '是否开启Webhook提醒：0否 1是',
  `webhook_url` varchar(512) NULL DEFAULT NULL COMMENT 'HTTPS Webhook地址',
  `webhook_secret_cipher` varchar(512) NULL DEFAULT NULL COMMENT 'AES-256-GCM加密后的Webhook签名密钥',
  `remind_exam_24h` tinyint NOT NULL DEFAULT 1 COMMENT '考前24h提醒：0否 1是',
  `remind_appt_2h` tinyint NOT NULL DEFAULT 1 COMMENT '约车前2h提醒：0否 1是',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ext_pref_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='站外提醒订阅偏好配置';

-- 5. 站外提醒幂等防重与投递日志表（§2.2）
CREATE TABLE IF NOT EXISTS `biz_external_reminder_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `reminder_type` varchar(32) NOT NULL COMMENT '提醒类型：EXAM_24H/APPT_2H/TEST',
  `target_id` bigint NOT NULL COMMENT '关联业务ID(0表示手动测试)',
  `channel_type` varchar(32) NOT NULL COMMENT '通道类型：EMAIL/WEBHOOK/DEV_LOG',
  `target_masked` varchar(255) NULL DEFAULT NULL COMMENT '脱敏目标(邮箱掩码或去query的URL)',
  `dedup_key` varchar(128) NOT NULL COMMENT '幂等防重去重键',
  `status` varchar(24) NOT NULL COMMENT '状态：SENT/DEGRADED_DEV_LOG/FAILED',
  `error_message` varchar(255) NULL DEFAULT NULL COMMENT '失败脱敏摘要',
  `sent_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '投递时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ext_reminder_dedup` (`dedup_key`),
  KEY `idx_ext_log_user_time` (`user_id`, `sent_at` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='站外提醒幂等防重与投递日志';

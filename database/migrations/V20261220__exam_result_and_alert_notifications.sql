-- Package 3 (AC-AL-01 / AC-AL-02): Additive-only schema migration for:
-- 1. Real exam score & lookup index on biz_exam_registration (FAILED status supported in application state machine);
-- 2. In-app real-time alert & reminder notification table (biz_alert_notification);
-- 3. Per-user Scheme A auto-forward & cooldown preference table (sys_alert_preference).

ALTER TABLE `biz_exam_registration`
  ADD COLUMN `exam_score` int NULL COMMENT '真实考试成绩(0-100)' AFTER `status`,
  ADD INDEX `idx_exam_reg_school_student_subj` (`school_id`, `student_id`, `exam_subject`, `status`);

CREATE TABLE IF NOT EXISTS `biz_alert_notification` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `school_id` bigint NULL COMMENT '所属驾校ID',
  `recipient_user_id` bigint NOT NULL COMMENT '接收人sys_user.id',
  `recipient_role` varchar(32) NOT NULL COMMENT 'SCHOOL/COACH/STUDENT',
  `sender_user_id` bigint NULL COMMENT '发送人sys_user.id(NULL表示系统预警)',
  `sender_role` varchar(32) NOT NULL COMMENT 'SYSTEM/SCHOOL/COACH',
  `alert_type` varchar(32) NOT NULL COMMENT 'MONITOR_ALERT/ACTION_REMINDER',
  `rule_code` varchar(64) NOT NULL COMMENT '规则编码或MANUAL_REMINDER',
  `severity` varchar(16) NOT NULL COMMENT 'HIGH/MEDIUM/INFO',
  `target_type` varchar(16) NULL COMMENT 'COACH/STUDENT',
  `target_id` bigint NULL COMMENT 'sys_coach.id或sys_student.id',
  `target_name` varchar(64) NULL COMMENT '对象脱敏显示名',
  `title` varchar(128) NOT NULL COMMENT '预警或提醒标题',
  `content` varchar(512) NOT NULL COMMENT '预警或提醒正文',
  `action_path` varchar(128) NULL COMMENT '白名单前端跳转路径',
  `dedup_key` varchar(128) NULL COMMENT '冷却去重键',
  `status` varchar(16) NOT NULL DEFAULT 'UNREAD' COMMENT 'UNREAD/READ/HANDLED',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `read_time` datetime NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  INDEX `idx_alert_recipient_status_time` (`recipient_user_id`, `status`, `create_time`),
  INDEX `idx_alert_dedup_time` (`dedup_key`, `create_time`),
  INDEX `idx_alert_school_time` (`school_id`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='站内实时预警与督促提醒';

CREATE TABLE IF NOT EXISTS `sys_alert_preference` (
  `user_id` bigint NOT NULL COMMENT '驾校或教练的sys_user.id',
  `role_code` varchar(32) NOT NULL COMMENT 'SCHOOL/COACH',
  `auto_forward_enabled` tinyint NOT NULL DEFAULT 0 COMMENT '高危预警是否同步自动直发提醒给对方(0否 1是)',
  `cooldown_hours` int NOT NULL DEFAULT 24 COMMENT '同规则同对象冷却小时数(1-168)',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='实时提醒偏好设置';

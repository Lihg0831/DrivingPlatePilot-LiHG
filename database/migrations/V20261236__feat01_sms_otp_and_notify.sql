-- 商用功能 FEAT-01：真实短信 OTP 发送脱敏流水表、站外短信提醒偏好列与手机号索引。
-- 严格 Additive-Only、零 INSERT INTO、零外键约束、零触碰 biz_review、所有新表 utf8mb4_unicode_ci。

CREATE TABLE IF NOT EXISTS `sys_sms_send_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `phone_hash` char(64) NOT NULL COMMENT '手机号单向哈希（严禁存明文手机号）',
  `phone_masked` varchar(32) NOT NULL COMMENT '脱敏手机号（如 138****1234）',
  `biz_type` varchar(32) NOT NULL COMMENT '业务类型：LOGIN/BIND_PHONE/PASSWORD_RESET/NOTIFY_BOOKING/NOTIFY_ENROLLMENT/NOTIFY_EXAM_24H/NOTIFY_APPT_2H/ACCOUNT_DELETE/TEST',
  `provider` varchar(24) NOT NULL COMMENT '通道提供商：ALIYUN/TENCENT/DEVLOG',
  `send_status` varchar(24) NOT NULL COMMENT '发送状态：SENT/DEGRADED_DEV_LOG/FAILED',
  `vendor_msg_id` varchar(128) NULL DEFAULT NULL COMMENT '短信服务商回执ID',
  `error_code` varchar(64) NULL DEFAULT NULL COMMENT '失败错误码（脱敏）',
  `ip_hash` char(64) NULL DEFAULT NULL COMMENT '客户端IP单向哈希',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_sms_phone_time` (`phone_hash`, `created_at` DESC),
  KEY `idx_sms_biz_time` (`biz_type`, `created_at` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='短信OTP与通知发送脱敏流水（严禁存明文手机号与OTP）';

ALTER TABLE `biz_external_reminder_pref`
  ADD COLUMN `sms_enabled` tinyint NOT NULL DEFAULT 0 COMMENT '是否开启短信提醒：0否 1是' AFTER `webhook_secret_cipher`;

ALTER TABLE `sys_user`
  ADD INDEX `idx_sys_user_phone` (`phone`);

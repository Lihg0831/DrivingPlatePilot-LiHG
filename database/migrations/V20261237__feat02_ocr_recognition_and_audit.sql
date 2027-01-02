-- FEAT-02: 证件 OCR 自动识别任务审计日志与业务表加性关联列。
-- 严格 Additive-Only、零 INSERT INTO、零外键约束、零触碰 biz_review、新表 utf8mb4_unicode_ci。

-- 1. 证件 OCR 识别任务脱敏日志表（严禁明文存身份证号或完整 OCR 原始 JSON）
CREATE TABLE IF NOT EXISTS `biz_ocr_task_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `user_id` bigint NULL DEFAULT NULL COMMENT '操作用户ID（入驻注册前匿名会话可为空）',
  `session_key` varchar(64) NULL DEFAULT NULL COMMENT '脱敏会话/限流追踪键',
  `doc_type` varchar(32) NOT NULL COMMENT '证件类型：ID_CARD_FRONT/MEDICAL_CERT/BUSINESS_LICENSE/COACH_LICENSE',
  `media_file_id` bigint NOT NULL COMMENT '关联 sys_media_file.id',
  `provider` varchar(24) NOT NULL COMMENT '识别通道：ALIYUN/BAIDU/LOCAL_MOCK',
  `status` varchar(24) NOT NULL COMMENT '任务状态：SUCCEEDED/DEGRADED_MOCK/FAILED',
  `avg_confidence` decimal(5, 2) NOT NULL DEFAULT 0.00 COMMENT '平均置信度（0.00-100.00）',
  `extracted_diff_flag` tinyint NOT NULL DEFAULT 0 COMMENT '填报提交值与OCR提取值差异标记：0一致 1有修改/存疑',
  `extracted_summary_masked` varchar(512) NULL DEFAULT NULL COMMENT '脱敏字段比对摘要（严禁明文身份证或原始JSON）',
  `cost_cents` int NOT NULL DEFAULT 0 COMMENT '识别成本（分）',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_ocr_user_time` (`user_id`, `created_at` DESC),
  KEY `idx_ocr_media` (`media_file_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='证件OCR识别任务脱敏日志表';

-- 2. 招生线索表追加证件文件与 OCR 任务关联列
ALTER TABLE `biz_enrollment`
  ADD COLUMN `id_card_file_id` bigint NULL DEFAULT NULL COMMENT '身份证附件 sys_media_file.id' AFTER `id_card_masked`,
  ADD COLUMN `medical_cert_file_id` bigint NULL DEFAULT NULL COMMENT '体检证明附件 sys_media_file.id' AFTER `id_card_file_id`,
  ADD COLUMN `ocr_task_id` bigint NULL DEFAULT NULL COMMENT '关联 OCR 任务 ID' AFTER `medical_cert_file_id`;

-- 3. 驾校表追加营业执照 OCR 任务关联列
ALTER TABLE `sys_school`
  ADD COLUMN `ocr_task_id` bigint NULL DEFAULT NULL COMMENT '营业执照 OCR 任务 ID' AFTER `license_attachment_file_id`;

-- 4. 教练表追加教练证 OCR 任务关联列
ALTER TABLE `sys_coach`
  ADD COLUMN `ocr_task_id` bigint NULL DEFAULT NULL COMMENT '教练证 OCR 任务 ID' AFTER `license_attachment_file_id`;

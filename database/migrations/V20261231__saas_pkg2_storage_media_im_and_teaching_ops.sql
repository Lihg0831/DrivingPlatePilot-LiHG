-- 商用 SaaS 演进包 2：统一对象存储与富媒体元数据、公安部 162 号令合规与可配置学时门槛、
-- 预约时段区间防重叠、教练周排班与请假、教练车资产台账、学员换教练/退学流转及分阶段评价/驾校回复/申诉治理。
-- 严格 Additive-Only，历史行 NULL 语义完全向后兼容，严禁触碰 biz_review.uk_student_user。

-- 1. 统一对象存储元数据与权限绑定表（§2.1 / §3）
CREATE TABLE IF NOT EXISTS `sys_media_file` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `object_key` varchar(255) NOT NULL COMMENT '对象存储逻辑键（唯一）',
  `storage_provider` varchar(16) NOT NULL DEFAULT 'LOCAL' COMMENT '存储提供方：LOCAL/S3',
  `bucket` varchar(64) NULL DEFAULT NULL COMMENT '桶名称（S3模式有效）',
  `biz_scope` varchar(32) NOT NULL COMMENT '业务作用域：AVATAR/QUALIFICATION_DOC/APPEAL_EVIDENCE/QUESTION_IMAGE/VENUE_MAP/CHAT_MEDIA',
  `visibility` varchar(16) NOT NULL DEFAULT 'PRIVATE' COMMENT '可见性：PUBLIC/PRIVATE',
  `original_filename` varchar(255) NULL DEFAULT NULL COMMENT '原始文件名（脱敏截断）',
  `mime_type` varchar(64) NOT NULL COMMENT 'Magic Byte 识别后的真实 MIME 类型',
  `size_bytes` bigint NOT NULL COMMENT '文件字节大小',
  `sha256` char(64) NOT NULL COMMENT '文件 SHA-256 十六进制摘要',
  `duration_sec` int NULL DEFAULT NULL COMMENT '语音时长（秒，仅音频有效）',
  `width` int NULL DEFAULT NULL COMMENT '图片宽度（像素）',
  `height` int NULL DEFAULT NULL COMMENT '图片高度（像素）',
  `uploader_user_id` bigint NULL DEFAULT NULL COMMENT '上传人sys_user.id',
  `uploader_guest_session_id` bigint NULL DEFAULT NULL COMMENT '游客上传会话ID',
  `school_id` bigint NULL DEFAULT NULL COMMENT '归属驾校ID（如申诉佐证、入驻资质）',
  `owner_ref_type` varchar(32) NULL DEFAULT NULL COMMENT '绑定业务对象类型：SCHOOL/COACH/CHAT_MESSAGE/REVIEW_APPEAL等',
  `owner_ref_id` bigint NULL DEFAULT NULL COMMENT '绑定业务对象ID',
  `bind_status` varchar(24) NOT NULL DEFAULT 'BOUND' COMMENT '绑定状态：PENDING_BIND/BOUND/DELETED',
  `expires_at` datetime NULL DEFAULT NULL COMMENT 'PENDING_BIND 过期时间',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0正常 1已删除',
  `deleted_at` datetime NULL DEFAULT NULL COMMENT '删除时间',
  `deleted_by` bigint NULL DEFAULT NULL COMMENT '删除操作人userId',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_media_object_key` (`object_key`),
  KEY `idx_media_scope_ref` (`biz_scope`, `owner_ref_type`, `owner_ref_id`),
  KEY `idx_media_uploader` (`uploader_user_id`, `create_time` DESC),
  KEY `idx_media_bind_expire` (`bind_status`, `expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='统一对象存储元数据与权限绑定表';

-- 2. 教练周排班模板表（§2.1 / §5.2）
CREATE TABLE IF NOT EXISTS `biz_coach_schedule` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `school_id` bigint NOT NULL COMMENT '所属驾校ID',
  `coach_id` bigint NOT NULL COMMENT '教练ID（sys_coach.id）',
  `day_of_week` tinyint NOT NULL COMMENT '星期（1=周一..7=周日）',
  `start_time` time NOT NULL COMMENT '排班开始时间',
  `end_time` time NOT NULL COMMENT '排班结束时间',
  `slot_minutes` int NOT NULL DEFAULT 120 COMMENT '单节默认时长（分钟）',
  `enabled` tinyint NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_coach_dow_start` (`coach_id`, `day_of_week`, `start_time`),
  KEY `idx_schedule_school_coach` (`school_id`, `coach_id`, `enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='教练周排班模板';

-- 3. 教练请假与调休屏蔽表（§2.1 / §5.2）
CREATE TABLE IF NOT EXISTS `biz_coach_leave` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `school_id` bigint NOT NULL COMMENT '所属驾校ID',
  `coach_id` bigint NOT NULL COMMENT '教练ID（sys_coach.id）',
  `leave_start` datetime NOT NULL COMMENT '请假开始时间',
  `leave_end` datetime NOT NULL COMMENT '请假结束时间',
  `reason` varchar(255) NOT NULL COMMENT '请假事由',
  `status` varchar(24) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/APPROVED/REJECTED/CANCELLED',
  `reviewer_user_id` bigint NULL DEFAULT NULL COMMENT '审批人userId',
  `review_remark` varchar(255) NULL DEFAULT NULL COMMENT '审批备注',
  `reviewed_at` datetime NULL DEFAULT NULL COMMENT '审批时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_leave_coach_range` (`coach_id`, `status`, `leave_start`, `leave_end`),
  KEY `idx_leave_school_status` (`school_id`, `status`, `create_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='教练请假与调休屏蔽';

-- 4. 教练车资产台账表（§2.1 / §5.3）
CREATE TABLE IF NOT EXISTS `biz_vehicle` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `school_id` bigint NOT NULL COMMENT '所属驾校ID',
  `plate_no` varchar(24) NOT NULL COMMENT '车牌号',
  `model_name` varchar(64) NULL DEFAULT NULL COMMENT '车型名称',
  `transmission_type` varchar(8) NOT NULL DEFAULT 'C1' COMMENT '驾照类型：C1/C2',
  `coach_id` bigint NULL DEFAULT NULL COMMENT '默认绑定教练ID（sys_coach.id）',
  `status` varchar(24) NOT NULL DEFAULT 'AVAILABLE' COMMENT 'AVAILABLE/MAINTENANCE/RETIRED',
  `inspection_expire_date` date NULL DEFAULT NULL COMMENT '年检到期日',
  `insurance_expire_date` date NULL DEFAULT NULL COMMENT '保险到期日',
  `remark` varchar(255) NULL DEFAULT NULL COMMENT '备注',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_school_plate` (`school_id`, `plate_no`),
  KEY `idx_vehicle_school_status` (`school_id`, `status`),
  KEY `idx_vehicle_coach` (`coach_id`),
  KEY `idx_vehicle_expire` (`status`, `inspection_expire_date`, `insurance_expire_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='教练车资产台账';

-- 5. 学员换教练/退学流转申请表（§2.1 / §6.1）
CREATE TABLE IF NOT EXISTS `biz_student_transfer_request` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `school_id` bigint NOT NULL COMMENT '所属驾校ID',
  `student_id` bigint NOT NULL COMMENT '学员ID（sys_student.id）',
  `student_user_id` bigint NOT NULL COMMENT '学员userId',
  `request_type` varchar(24) NOT NULL COMMENT 'CHANGE_COACH/WITHDRAW',
  `from_coach_id` bigint NULL DEFAULT NULL COMMENT '原教练ID',
  `to_coach_id` bigint NULL DEFAULT NULL COMMENT '目标教练ID（换教练必填）',
  `reason` varchar(512) NOT NULL COMMENT '申请原因',
  `status` varchar(24) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/APPROVED/REJECTED/CANCELLED',
  `handler_user_id` bigint NULL DEFAULT NULL COMMENT '审批人userId',
  `handle_remark` varchar(255) NULL DEFAULT NULL COMMENT '审批备注',
  `handled_at` datetime NULL DEFAULT NULL COMMENT '审批时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_transfer_school_status` (`school_id`, `status`, `create_time` DESC),
  KEY `idx_transfer_student` (`student_id`, `status`, `create_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学员换教练与退学流转申请';

-- 6. 学员分阶段评价表（§2.1 / §6.2，独立建表保护 biz_review.uk_student_user）
CREATE TABLE IF NOT EXISTS `biz_stage_review` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `student_user_id` bigint NOT NULL COMMENT '学员userId',
  `school_id` bigint NOT NULL COMMENT '所属驾校ID',
  `coach_id` bigint NOT NULL COMMENT '教练ID（sys_coach.id）',
  `stage_code` varchar(24) NOT NULL COMMENT '评价阶段：SUBJECT2/SUBJECT3/GRADUATION',
  `school_stars` tinyint NOT NULL COMMENT '驾校评分（1-5）',
  `coach_stars` tinyint NOT NULL COMMENT '教练评分（1-5）',
  `content` varchar(500) NULL DEFAULT NULL COMMENT '评价正文',
  `hidden` tinyint NOT NULL DEFAULT 0 COMMENT '0正常 1已屏蔽',
  `school_reply` varchar(500) NULL DEFAULT NULL COMMENT '驾校官方回复（每条评价限回复一次）',
  `school_reply_by` bigint NULL DEFAULT NULL COMMENT '驾校回复人userId',
  `school_reply_at` datetime NULL DEFAULT NULL COMMENT '驾校回复时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_stage_review_student_stage` (`student_user_id`, `stage_code`),
  KEY `idx_stage_review_school` (`school_id`, `hidden`, `create_time` DESC),
  KEY `idx_stage_review_coach` (`coach_id`, `hidden`, `create_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学员分阶段评价';

-- 7. 驾校评价申诉与管理员裁决表（§2.1 / §6.2）
CREATE TABLE IF NOT EXISTS `biz_review_appeal` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `review_type` varchar(24) NOT NULL COMMENT 'FINAL_REVIEW/STAGE_REVIEW',
  `review_id` bigint NOT NULL COMMENT '目标评价ID',
  `school_id` bigint NOT NULL COMMENT '申诉驾校ID',
  `appellant_user_id` bigint NOT NULL COMMENT '申诉人userId',
  `reason` varchar(512) NOT NULL COMMENT '申诉理由',
  `evidence_file_id` bigint NULL DEFAULT NULL COMMENT '佐证图片sys_media_file.id',
  `status` varchar(24) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/UPHELD_HIDDEN/REJECTED',
  `handler_user_id` bigint NULL DEFAULT NULL COMMENT '裁决管理员userId',
  `handle_remark` varchar(255) NULL DEFAULT NULL COMMENT '裁决说明',
  `handled_at` datetime NULL DEFAULT NULL COMMENT '裁决时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_appeal_status_time` (`status`, `create_time` DESC),
  KEY `idx_appeal_school` (`school_id`, `create_time` DESC),
  KEY `idx_appeal_target` (`review_type`, `review_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='驾校评价申诉与管理员裁决表';

-- 8. 既有 5 张表加性追加列与索引（§2.2）
ALTER TABLE `sys_school`
  ADD COLUMN `license_attachment_file_id` bigint NULL DEFAULT NULL COMMENT '营业执照/办学许可证附件ID' AFTER `audited_at`,
  ADD COLUMN `min_hours_subject2` decimal(4,1) NULL DEFAULT NULL COMMENT '科目二最低实操学时门槛（NULL沿用平台默认）' AFTER `license_attachment_file_id`,
  ADD COLUMN `min_hours_subject3` decimal(4,1) NULL DEFAULT NULL COMMENT '科目三最低实操学时门槛（NULL沿用平台默认）' AFTER `min_hours_subject2`,
  ADD COLUMN `strict_hours_enforcement` tinyint NOT NULL DEFAULT 0 COMMENT '162号令学时未达标策略：0提示WARN 1硬阻断BLOCK' AFTER `min_hours_subject3`;

ALTER TABLE `sys_coach`
  ADD COLUMN `license_attachment_file_id` bigint NULL DEFAULT NULL COMMENT '教练证附件ID' AFTER `invited_by_code`;

ALTER TABLE `sys_student`
  ADD COLUMN `learning_permit_issue_date` date NULL DEFAULT NULL COMMENT '162号令学习驾驶证明签发日（科目一通过日）' AFTER `learning_stage`,
  ADD COLUMN `learning_permit_expire_date` date NULL DEFAULT NULL COMMENT '162号令学习驾驶证明3年有效期截止日' AFTER `learning_permit_issue_date`,
  ADD COLUMN `withdraw_status` varchar(24) NULL DEFAULT NULL COMMENT '学籍退学状态：NULL正常 / WITHDRAWN已退学' AFTER `learning_permit_expire_date`,
  ADD COLUMN `withdrawn_at` datetime NULL DEFAULT NULL COMMENT '退学批准时间' AFTER `withdraw_status`,
  ADD KEY `idx_student_permit_expire` (`learning_permit_expire_date`);

ALTER TABLE `biz_appointment`
  ADD COLUMN `duration_minutes` int NOT NULL DEFAULT 120 COMMENT '预约时长（分钟，默认120）' AFTER `appointment_time`,
  ADD COLUMN `appointment_end_time` datetime NULL DEFAULT NULL COMMENT '预约结束时间（历史NULL按appointment_time+duration_minutes折算）' AFTER `duration_minutes`,
  ADD COLUMN `vehicle_id` bigint NULL DEFAULT NULL COMMENT '分配教练车ID（biz_vehicle.id）' AFTER `appointment_end_time`,
  ADD KEY `idx_appt_coach_range` (`coach_id`, `status`, `appointment_time`, `appointment_end_time`),
  ADD KEY `idx_appt_student_range` (`student_id`, `status`, `appointment_time`, `appointment_end_time`),
  ADD KEY `idx_appt_vehicle_range` (`vehicle_id`, `status`, `appointment_time`, `appointment_end_time`);

ALTER TABLE `biz_review`
  ADD COLUMN `school_reply` varchar(500) NULL DEFAULT NULL COMMENT '驾校官方回复（每条评价限回复一次）' AFTER `hidden`,
  ADD COLUMN `school_reply_by` bigint NULL DEFAULT NULL COMMENT '驾校回复人userId' AFTER `school_reply`,
  ADD COLUMN `school_reply_at` datetime NULL DEFAULT NULL COMMENT '驾校回复时间' AFTER `school_reply_by`;

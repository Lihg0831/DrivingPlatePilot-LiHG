-- FEAT-03：通过率预测快照与「不过包赔」考试险联动。
-- 严格 Additive-Only，3 张新表全部采用 ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci，零外键约束，零 INSERT。
-- 既有表仅向 biz_training_package 与 biz_tuition_order 加性追加保险相关可空/默认值列。

-- 1. 学员通过率预测快照表
CREATE TABLE IF NOT EXISTS `biz_pass_rate_snapshot` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `student_id` bigint NOT NULL COMMENT '学员ID（sys_student.id）',
  `subject` varchar(16) NOT NULL COMMENT '科目：SUBJECT1/SUBJECT2/SUBJECT3/SUBJECT4',
  `predicted_rate` decimal(5, 2) NULL DEFAULT NULL COMMENT '预测通过率（0-100，冷启动样本不足时为NULL）',
  `confidence_level` varchar(16) NOT NULL COMMENT '置信度等级：INSUFFICIENT_DATA/LOW/MEDIUM/HIGH',
  `data_completeness` decimal(5, 2) NOT NULL DEFAULT 0.00 COMMENT '数据完整度（0-100）',
  `risk_level` varchar(16) NOT NULL COMMENT '风险等级：LOW/MEDIUM/HIGH/UNKNOWN',
  `factors_json` text NOT NULL COMMENT '特征贡献度与Top3提分杠杆因子JSON',
  `actual_passed` tinyint NULL DEFAULT NULL COMMENT '真实考试结果回写：1通过 0未通过 NULL待考',
  `exam_reg_id` bigint NULL DEFAULT NULL COMMENT '关联真实报考记录ID',
  `snapshot_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '快照生成时间',
  PRIMARY KEY (`id`),
  KEY `idx_prs_student_subj` (`student_id`, `subject`, `snapshot_time` DESC),
  KEY `idx_prs_calib` (`actual_passed`, `subject`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学员通过率预测快照';

-- 2. 「不过包赔」考试险保单表
CREATE TABLE IF NOT EXISTS `biz_insurance_policy` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `policy_no` varchar(40) NOT NULL COMMENT '保单号（唯一）',
  `student_id` bigint NOT NULL COMMENT '学员ID（sys_student.id）',
  `student_user_id` bigint NOT NULL COMMENT '学员userId（sys_user.id）',
  `order_id` bigint NULL DEFAULT NULL COMMENT '关联学费订单ID（随套餐加购时有效）',
  `exam_reg_id` bigint NULL DEFAULT NULL COMMENT '关联约考记录ID（独立投保时有效）',
  `provider` varchar(32) NOT NULL COMMENT '保险网关提供方：LOCAL_MOCK 等',
  `subject` varchar(16) NOT NULL COMMENT '保障科目：ALL/SUBJECT1/SUBJECT2/SUBJECT3/SUBJECT4',
  `premium_cents` int NOT NULL COMMENT '保费（分）',
  `coverage_cents` int NOT NULL COMMENT '最高赔付保额（分）',
  `status` varchar(24) NOT NULL COMMENT '保单状态：ACTIVE/CLAIMED/EXPIRED/CANCELLED',
  `idempotency_key` varchar(64) NOT NULL COMMENT '防重复投保幂等键',
  `issued_at` datetime NOT NULL COMMENT '签发生效时间',
  `expires_at` datetime NOT NULL COMMENT '保障到期时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ins_policy_no` (`policy_no`),
  UNIQUE KEY `uk_ins_idempotency_key` (`idempotency_key`),
  KEY `idx_ins_pol_student` (`student_user_id`, `status`),
  KEY `idx_ins_pol_exam` (`exam_reg_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='考试险保单';

-- 3. 考试险理赔待办与审核表
CREATE TABLE IF NOT EXISTS `biz_insurance_claim` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `claim_no` varchar(40) NOT NULL COMMENT '理赔单号（唯一）',
  `policy_id` bigint NOT NULL COMMENT '关联保单ID',
  `student_id` bigint NOT NULL COMMENT '学员ID',
  `student_user_id` bigint NOT NULL COMMENT '学员userId',
  `fail_exam_reg_id` bigint NOT NULL COMMENT '触发理赔的未通过报考记录ID',
  `evidence_media_id` bigint NULL DEFAULT NULL COMMENT '补考费/成绩凭证 sys_media_file.id',
  `claim_cents` int NOT NULL COMMENT '申请/赔付金额（分）',
  `status` varchar(24) NOT NULL COMMENT '理赔状态：TODO/SUBMITTED/APPROVED/PAID/REJECTED',
  `reviewer_user_id` bigint NULL DEFAULT NULL COMMENT '审核管理员userId',
  `reviewer_note` varchar(255) NULL DEFAULT NULL COMMENT '审核说明',
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ins_claim_no` (`claim_no`),
  UNIQUE KEY `uk_claim_policy_exam` (`policy_id`, `fail_exam_reg_id`),
  KEY `idx_ins_claim_student` (`student_user_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='考试险理赔记录';

-- 4. 既有表加性扩展：班型套餐与学费订单
ALTER TABLE `biz_training_package`
  ADD COLUMN `insurance_optional` tinyint NOT NULL DEFAULT 1 COMMENT '是否支持加购不过包赔考试险：0否 1是' AFTER `agreement_template_id`,
  ADD COLUMN `insurance_premium_cents` int NULL DEFAULT 9900 COMMENT '考试险保费（分）' AFTER `insurance_optional`,
  ADD COLUMN `insurance_coverage_cents` int NULL DEFAULT 50000 COMMENT '考试险保额（分）' AFTER `insurance_premium_cents`;

ALTER TABLE `biz_tuition_order`
  ADD COLUMN `insurance_selected` tinyint NOT NULL DEFAULT 0 COMMENT '是否勾选加购考试险：0否 1是' AFTER `auto_enrolled`,
  ADD COLUMN `insurance_policy_id` bigint NULL DEFAULT NULL COMMENT '关联签发保单ID' AFTER `insurance_selected`;

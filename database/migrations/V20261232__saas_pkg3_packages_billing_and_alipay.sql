-- 商用 SaaS 演进包 3：班型套餐、电子培训协议、学费订单与分期账单、支付交易与对账流水、原路退款申请、校级虚拟分账台账。
-- 严格 Additive-Only，8 张新表全部采用 ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci，零外键约束。
-- 既有表仅向 biz_enrollment 加性追加 order_id、package_name 与 idx_enrollment_order，历史行 NULL 语义完全向后兼容。

-- 1. 驾校班型套餐配置表（§2.1 / §4.1）
CREATE TABLE IF NOT EXISTS `biz_training_package` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `school_id` bigint NOT NULL COMMENT '所属驾校ID',
  `package_code` varchar(32) NOT NULL COMMENT '班型编码（校内唯一）',
  `name` varchar(128) NOT NULL COMMENT '班型名称',
  `license_type` varchar(16) NOT NULL DEFAULT 'C1' COMMENT '驾照类型：C1/C2',
  `training_mode` varchar(32) NOT NULL DEFAULT 'STANDARD' COMMENT '班型模式：STANDARD/VIP/EXPRESS/NIGHT',
  `price` decimal(10, 2) NOT NULL COMMENT '现价/实付总价（元）',
  `original_price` decimal(10, 2) NULL DEFAULT NULL COMMENT '原价/划线价（元）',
  `allow_installment` tinyint NOT NULL DEFAULT 0 COMMENT '是否允许分期：0否 1是',
  `installment_plan_json` text NULL COMMENT '分期计划JSON数组（phaseNo/title/ratio/dueDays）',
  `included_hours` decimal(5, 1) NULL DEFAULT NULL COMMENT '包含实操学时',
  `features_json` text NULL COMMENT '班型权益标签JSON数组',
  `description` varchar(512) NULL DEFAULT NULL COMMENT '班型简介',
  `agreement_template_id` bigint NULL DEFAULT NULL COMMENT '指定电子培训协议模板ID',
  `sort_order` int NOT NULL DEFAULT 0 COMMENT '展示排序',
  `status` varchar(24) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE/INACTIVE',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0正常 1已删除',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_school_pkg_code` (`school_id`, `package_code`),
  KEY `idx_pkg_school_status` (`school_id`, `status`, `deleted`, `sort_order`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='驾校班型套餐配置';

-- 2. 电子培训协议模板表（§2.1 / §4.2）
CREATE TABLE IF NOT EXISTS `biz_agreement_template` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `school_id` bigint NOT NULL DEFAULT 0 COMMENT '所属驾校ID（0表示平台默认兜底模板）',
  `title` varchar(128) NOT NULL COMMENT '协议标题',
  `version` varchar(32) NOT NULL COMMENT '版本号',
  `content_html` mediumtext NOT NULL COMMENT '协议模板HTML正文（含占位符）',
  `clauses_json` text NULL COMMENT '结构化条款JSON',
  `is_default` tinyint NOT NULL DEFAULT 0 COMMENT '是否默认模板：0否 1是',
  `status` varchar(24) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE/INACTIVE',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_agr_tpl_school` (`school_id`, `status`, `is_default`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='电子培训协议模板';

-- 3. 学费订单主表（§2.1 / §4.3）
CREATE TABLE IF NOT EXISTS `biz_tuition_order` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `order_no` varchar(40) NOT NULL COMMENT '学费订单号（唯一）',
  `school_id` bigint NOT NULL COMMENT '所属驾校ID',
  `package_id` bigint NOT NULL COMMENT '班型套餐ID',
  `package_name` varchar(128) NOT NULL COMMENT '班型名称快照',
  `license_type` varchar(16) NOT NULL DEFAULT 'C1' COMMENT '驾照类型快照',
  `coach_id` bigint NULL DEFAULT NULL COMMENT '意向教练ID',
  `student_user_id` bigint NOT NULL COMMENT '下单学员userId',
  `student_id` bigint NULL DEFAULT NULL COMMENT '自动建档后关联sys_student.id',
  `enrollment_id` bigint NULL DEFAULT NULL COMMENT '自动建档后关联biz_enrollment.id',
  `applicant_name` varchar(64) NOT NULL COMMENT '报名人姓名',
  `phone` varchar(32) NOT NULL COMMENT '联系电话',
  `email` varchar(128) NULL DEFAULT NULL COMMENT '联系邮箱',
  `payment_mode` varchar(24) NOT NULL COMMENT '支付方式：FULL全款 / INSTALLMENT分期',
  `total_amount` decimal(10, 2) NOT NULL COMMENT '订单总金额（元）',
  `paid_amount` decimal(10, 2) NOT NULL DEFAULT 0.00 COMMENT '累计已付金额（元）',
  `refunded_amount` decimal(10, 2) NOT NULL DEFAULT 0.00 COMMENT '累计已退金额（元）',
  `platform_fee_rate` decimal(6, 4) NOT NULL DEFAULT 0.0000 COMMENT '下单锁定的平台费率',
  `status` varchar(24) NOT NULL DEFAULT 'PENDING_PAY' COMMENT 'PENDING_PAY/PARTIAL_PAID/PAID/PARTIAL_REFUNDED/REFUNDING/REFUNDED/CANCELLED/CLOSED',
  `agreement_id` bigint NULL DEFAULT NULL COMMENT '签署电子培训协议快照ID',
  `auto_enrolled` tinyint NOT NULL DEFAULT 0 COMMENT '是否已完成支付后自动建档：0否 1是',
  `remark` varchar(255) NULL DEFAULT NULL COMMENT '订单备注',
  `expire_time` datetime NULL DEFAULT NULL COMMENT '首期未付自动关闭截止时间',
  `paid_at` datetime NULL DEFAULT NULL COMMENT '全额付清时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tuition_order_no` (`order_no`),
  KEY `idx_order_student` (`student_user_id`, `status`, `create_time` DESC),
  KEY `idx_order_school` (`school_id`, `status`, `create_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学费订单主表';

-- 4. 学费期次账单表（§2.1 / §4.3）
CREATE TABLE IF NOT EXISTS `biz_tuition_bill` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `bill_no` varchar(40) NOT NULL COMMENT '期次账单号（唯一）',
  `order_id` bigint NOT NULL COMMENT '所属学费订单ID',
  `school_id` bigint NOT NULL COMMENT '所属驾校ID',
  `student_user_id` bigint NOT NULL COMMENT '学员userId',
  `phase_no` int NOT NULL DEFAULT 1 COMMENT '期次序号（从1递增）',
  `phase_title` varchar(64) NOT NULL COMMENT '期次名称（如全款学费/第1期定金）',
  `amount` decimal(10, 2) NOT NULL COMMENT '本期应付金额（元）',
  `paid_amount` decimal(10, 2) NOT NULL DEFAULT 0.00 COMMENT '本期已付金额（元）',
  `refunded_amount` decimal(10, 2) NOT NULL DEFAULT 0.00 COMMENT '本期已退金额（元）',
  `due_date` date NULL DEFAULT NULL COMMENT '建议缴费日期',
  `status` varchar(24) NOT NULL DEFAULT 'UNPAID' COMMENT 'UNPAID/PAYING/PAID/PARTIAL_REFUNDED/REFUNDED/CLOSED',
  `paid_at` datetime NULL DEFAULT NULL COMMENT '本期支付完成时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bill_no` (`bill_no`),
  UNIQUE KEY `uk_order_phase` (`order_id`, `phase_no`),
  KEY `idx_bill_school_status` (`school_id`, `status`, `due_date`),
  KEY `idx_bill_student_status` (`student_user_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学费期次账单';

-- 5. 支付交易与对账流水表（§2.1 / §3.3）
CREATE TABLE IF NOT EXISTS `biz_payment_transaction` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `out_trade_no` varchar(64) NOT NULL COMMENT '商户外部交易号（唯一）',
  `gateway_trade_no` varchar(64) NULL DEFAULT NULL COMMENT '支付网关交易号',
  `order_id` bigint NOT NULL COMMENT '学费订单ID',
  `bill_id` bigint NOT NULL COMMENT '期次账单ID',
  `school_id` bigint NOT NULL COMMENT '所属驾校ID',
  `student_user_id` bigint NOT NULL COMMENT '学员userId',
  `provider` varchar(24) NOT NULL COMMENT '网关提供方：ALIPAY_SANDBOX/ALIPAY_PROD/LOCAL_MOCK',
  `channel` varchar(16) NOT NULL COMMENT '支付渠道：PC_PAGE/WAP_H5/MOCK_CASHIER',
  `amount` decimal(10, 2) NOT NULL COMMENT '发起交易金额（元）',
  `buyer_amount` decimal(10, 2) NULL DEFAULT NULL COMMENT '网关实收金额（元）',
  `status` varchar(24) NOT NULL DEFAULT 'INIT' COMMENT 'INIT/WAIT_BUYER_PAY/SUCCESS/FAILED/CLOSED',
  `notify_verified` tinyint NOT NULL DEFAULT 0 COMMENT '是否已通过回调验签：0否 1是',
  `notify_payload` text NULL COMMENT '脱敏后的通知关键字段摘要',
  `last_reconciled_at` datetime NULL DEFAULT NULL COMMENT '最近一次对账时间',
  `reconcile_status` varchar(24) NULL DEFAULT NULL COMMENT 'PENDING/MATCHED/COMPENSATED/MISMATCH/DUPLICATE_PAID/CLOSED_ORDER_PAID/SCHOOL_CONFLICT',
  `paid_at` datetime NULL DEFAULT NULL COMMENT '交易成功时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_out_trade_no` (`out_trade_no`),
  KEY `idx_pay_tx_bill` (`bill_id`, `status`),
  KEY `idx_pay_tx_gateway` (`gateway_trade_no`),
  KEY `idx_pay_tx_reconcile` (`status`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='支付交易与对账流水';

-- 6. 电子培训协议签署快照表（§2.1 / §4.2）
CREATE TABLE IF NOT EXISTS `biz_training_agreement` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `agreement_no` varchar(40) NOT NULL COMMENT '协议编号（唯一）',
  `order_id` bigint NOT NULL COMMENT '关联学费订单ID（每单一份）',
  `template_id` bigint NOT NULL COMMENT '模板ID（0表示内置兜底模板）',
  `template_version` varchar(32) NOT NULL COMMENT '模板版本号快照',
  `school_id` bigint NOT NULL COMMENT '所属驾校ID',
  `student_user_id` bigint NOT NULL COMMENT '签署学员userId',
  `enrollment_id` bigint NULL DEFAULT NULL COMMENT '自动建档后关联biz_enrollment.id',
  `title` varchar(128) NOT NULL COMMENT '协议标题',
  `party_a_snapshot_json` text NOT NULL COMMENT '甲方（驾校）主体快照JSON',
  `party_b_snapshot_json` text NOT NULL COMMENT '乙方（学员脱敏）主体快照JSON',
  `package_snapshot_json` text NOT NULL COMMENT '班型费用与学时快照JSON',
  `content_html` mediumtext NOT NULL COMMENT '渲染转义后的不可变协议HTML正文',
  `content_sha256` char(64) NOT NULL COMMENT '正文UTF-8 SHA-256摘要',
  `archive_file_id` bigint NULL DEFAULT NULL COMMENT '对象存储归档sys_media_file.id',
  `status` varchar(24) NOT NULL DEFAULT 'SIGNED' COMMENT '状态：SIGNED/VOIDED',
  `signed_ip` varchar(64) NULL DEFAULT NULL COMMENT '签署客户端IP',
  `signed_at` datetime NOT NULL COMMENT '签署时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agreement_no` (`agreement_no`),
  UNIQUE KEY `uk_agreement_order` (`order_id`),
  KEY `idx_agreement_student` (`student_user_id`, `signed_at` DESC),
  KEY `idx_agreement_school` (`school_id`, `signed_at` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='电子培训协议签署快照';

-- 7. 原路退款申请与审核表（§2.1 / §4.4）
CREATE TABLE IF NOT EXISTS `biz_refund_request` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `refund_no` varchar(40) NOT NULL COMMENT '退款单号（唯一）',
  `order_id` bigint NOT NULL COMMENT '学费订单ID',
  `bill_id` bigint NOT NULL COMMENT '期次账单ID',
  `payment_tx_id` bigint NOT NULL COMMENT '原成功支付交易ID',
  `school_id` bigint NOT NULL COMMENT '所属驾校ID',
  `student_user_id` bigint NOT NULL COMMENT '学员userId',
  `transfer_request_id` bigint NULL DEFAULT NULL COMMENT '关联退学申请ID（退学联动生成时有效）',
  `refund_amount` decimal(10, 2) NOT NULL COMMENT '申请退款金额（元）',
  `reason` varchar(512) NOT NULL COMMENT '退款原因',
  `status` varchar(24) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/APPROVED/REFUNDING/REFUNDED/REJECTED/FAILED/CANCELLED',
  `reviewer_user_id` bigint NULL DEFAULT NULL COMMENT '审核人userId',
  `review_remark` varchar(255) NULL DEFAULT NULL COMMENT '审核备注',
  `reviewed_at` datetime NULL DEFAULT NULL COMMENT '审核时间',
  `gateway_refund_no` varchar(64) NULL DEFAULT NULL COMMENT '支付网关退款单号',
  `refunded_at` datetime NULL DEFAULT NULL COMMENT '退款成功到账时间',
  `failure_reason` varchar(255) NULL DEFAULT NULL COMMENT '失败脱敏原因',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_refund_no` (`refund_no`),
  KEY `idx_refund_school_status` (`school_id`, `status`, `create_time` DESC),
  KEY `idx_refund_order` (`order_id`, `status`),
  KEY `idx_refund_student` (`student_user_id`, `create_time` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='原路退款申请与审核';

-- 8. 校级虚拟分账与结算台账表（§2.1 / §4.4）
CREATE TABLE IF NOT EXISTS `biz_school_ledger` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `ledger_no` varchar(40) NOT NULL COMMENT '分账流水号（唯一）',
  `school_id` bigint NOT NULL COMMENT '所属驾校ID',
  `order_id` bigint NOT NULL COMMENT '关联学费订单ID',
  `bill_id` bigint NOT NULL COMMENT '关联期次账单ID',
  `entry_type` varchar(24) NOT NULL COMMENT '流水类型：TUITION_INCOME/REFUND_DEDUCT',
  `ref_tx_id` bigint NULL DEFAULT NULL COMMENT '关联支付交易ID或退款单ID',
  `gross_amount` decimal(10, 2) NOT NULL COMMENT '交易总金额（收入为正，退款冲减为负）',
  `platform_fee_rate` decimal(6, 4) NOT NULL DEFAULT 0.0000 COMMENT '平台费率快照',
  `platform_fee_amount` decimal(10, 2) NOT NULL DEFAULT 0.00 COMMENT '平台手续费（收入为正，冲减为负）',
  `school_net_amount` decimal(10, 2) NOT NULL COMMENT '驾校应得净额（收入为正，冲减为负）',
  `settlement_status` varchar(24) NOT NULL DEFAULT 'PENDING_SETTLEMENT' COMMENT 'PENDING_SETTLEMENT/SETTLED',
  `settlement_batch_no` varchar(40) NULL DEFAULT NULL COMMENT '结算批次号',
  `settled_by` bigint NULL DEFAULT NULL COMMENT '结算确认管理员userId',
  `settled_at` datetime NULL DEFAULT NULL COMMENT '结算确认时间',
  `settlement_remark` varchar(255) NULL DEFAULT NULL COMMENT '结算备注',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ledger_no` (`ledger_no`),
  UNIQUE KEY `uk_ledger_entry_ref` (`entry_type`, `ref_tx_id`),
  KEY `idx_ledger_school_status` (`school_id`, `settlement_status`, `create_time` DESC),
  KEY `idx_ledger_batch` (`settlement_batch_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='校级虚拟分账与结算台账';

-- 9. 既有表加性追加（仅 biz_enrollment）
ALTER TABLE `biz_enrollment`
  ADD COLUMN `order_id` bigint NULL DEFAULT NULL COMMENT '关联学费订单ID（付费报名自动建档）' AFTER `handler_user_id`,
  ADD COLUMN `package_name` varchar(128) NULL DEFAULT NULL COMMENT '报名班型名称快照' AFTER `order_id`,
  ADD KEY `idx_enrollment_order` (`order_id`);

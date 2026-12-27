-- 12123 站内约考协同工作台：在 biz_exam_registration 追加可空官方约考状态、受理编号与回填时间字段
-- 所有新增列均允许 NULL，历史报考记录 100% 向后兼容

ALTER TABLE `biz_exam_registration`
  ADD COLUMN `official_booking_status` varchar(24) NULL DEFAULT NULL COMMENT '交管12123官方约考协同状态：NOT_BOOKED/BOOKED/CONFIRMED/CANCELLED' AFTER `remark`,
  ADD COLUMN `official_receipt_no` varchar(64) NULL DEFAULT NULL COMMENT '交管12123预约受理编号或凭证号' AFTER `official_booking_status`,
  ADD COLUMN `official_booked_at` datetime NULL DEFAULT NULL COMMENT '学员登记交管12123约考时间' AFTER `official_receipt_no`;

-- Rollback script paired with V20261229__exam_official_booking_sync.sql

ALTER TABLE `biz_exam_registration`
  DROP COLUMN `official_booked_at`,
  DROP COLUMN `official_receipt_no`,
  DROP COLUMN `official_booking_status`;

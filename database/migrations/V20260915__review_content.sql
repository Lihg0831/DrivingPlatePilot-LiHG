-- Add optional student review text.
ALTER TABLE `biz_review`
  ADD COLUMN `content` varchar(500) NULL COMMENT '文字评价' AFTER `coach_stars`;

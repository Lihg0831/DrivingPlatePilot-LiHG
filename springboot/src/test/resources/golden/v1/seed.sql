-- Golden Dataset v1 isolated synthetic seed script.
-- Targets dedicated test schema `jiakao_golden_eval` ONLY (never the production/dev schema).
-- Idempotent and rebuildable: cleans synthetic ID ranges (>= 9000) before re-inserting.
-- Zero real PII: synthetic names/codes, non-mobile phone placeholders (100xxxxxxxx), NULL emails/id cards.

CREATE DATABASE IF NOT EXISTS `jiakao_golden_eval`
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;

USE `jiakao_golden_eval`;

SET FOREIGN_KEY_CHECKS = 0;

DELETE FROM `biz_ai_agent_run` WHERE `id` BETWEEN 90001 AND 99999;
DELETE FROM `biz_review` WHERE `id` BETWEEN 90001 AND 99999;
DELETE FROM `biz_exam_registration` WHERE `id` BETWEEN 90001 AND 99999;
DELETE FROM `biz_training` WHERE `id` BETWEEN 90001 AND 99999;
DELETE FROM `biz_appointment` WHERE `id` BETWEEN 90001 AND 99999;
DELETE FROM `biz_enrollment` WHERE `id` BETWEEN 90001 AND 99999;
DELETE FROM `biz_wrong_book` WHERE `user_id` BETWEEN 9101 AND 9199;
DELETE FROM `biz_mock_exam` WHERE `user_id` BETWEEN 9101 AND 9199;
DELETE FROM `biz_question` WHERE `id` BETWEEN 90001 AND 90120;
DELETE FROM `biz_exam_venue` WHERE `id` BETWEEN 901 AND 999;
DELETE FROM `sys_student` WHERE `id` BETWEEN 9001 AND 9999;
DELETE FROM `sys_coach` WHERE `id` BETWEEN 901 AND 999;
DELETE FROM `sys_school` WHERE `id` BETWEEN 901 AND 999;
DELETE FROM `sys_user` WHERE `id` BETWEEN 9001 AND 9999;

SET FOREIGN_KEY_CHECKS = 1;

-- 1. Synthetic Schools (901: normal, 902: empty, 903: ~50 boundary, 904: >100 boundary & alert, 905: inactive)
INSERT INTO `sys_school`
(`id`, `name`, `city`, `short_name`, `license_no`, `address`, `contact_phone`, `contact_email`, `contact_name`, `work_hours`, `price_c1`, `price_c2`, `user_id`, `status`)
VALUES
(901, '合成示范驾校一', '合成市', '示范一校', 'SYNTH-LIC-901', '合成区学车路1号', '10000000901', NULL, '负责人甲', '08:00-18:00', 3200.00, 3500.00, 9301, 1),
(902, '合成空数据驾校二', '合成市', '空校二', 'SYNTH-LIC-902', '合成区学车路2号', '10000000902', NULL, '负责人乙', '08:00-18:00', 3200.00, 3500.00, 9302, 1),
(903, '合成边界驾校三', '合成市', '边界三校', 'SYNTH-LIC-903', '合成区学车路3号', '10000000903', NULL, '负责人丙', '08:00-18:00', 3200.00, 3500.00, 9303, 1),
(904, '合成大规模驾校四', '合成市', '大校四', 'SYNTH-LIC-904', '合成区学车路4号', '10000000904', NULL, '负责人丁', '08:00-18:00', 3200.00, 3500.00, 9304, 1),
(905, '合成停用驾校五', '合成市', '停用五校', 'SYNTH-LIC-905', '合成区学车路5号', '10000000905', NULL, '负责人戊', '08:00-18:00', 3200.00, 3500.00, 9305, 0);

-- 2. Synthetic Users (9101..9110 students, 9201..9210 coaches, 9301..9305 schools, 9401..9402 admins)
INSERT INTO `sys_user`
(`id`, `username`, `password`, `phone`, `email`, `nickname`, `avatar`, `role_code`, `school_id`, `status`, `token_version`)
VALUES
(9101, 'golden_stu_normal', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000101', NULL, '学员甲01', NULL, 'STUDENT', 901, 1, 0),
(9102, 'golden_stu_empty', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000102', NULL, '学员空02', NULL, 'STUDENT', 901, 1, 0),
(9103, 'golden_stu_b50', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000103', NULL, '学员界50', NULL, 'STUDENT', 901, 1, 0),
(9104, 'golden_stu_b105', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000104', NULL, '学员界105', NULL, 'STUDENT', 901, 1, 0),
(9105, 'golden_stu_alert', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000105', NULL, '学员危05', NULL, 'STUDENT', 901, 1, 0),
(9106, 'golden_stu_disabled', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000106', NULL, '学员停06', NULL, 'STUDENT', 901, 0, 0),
(9107, 'golden_stu_orphan_school', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000107', NULL, '学员未绑校', NULL, 'STUDENT', NULL, 1, 0),
(9108, 'golden_stu_orphan_coach', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000108', NULL, '学员未绑教', NULL, 'STUDENT', 901, 1, 0),
(9201, 'golden_coach_normal', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000201', NULL, '教练乙甲', NULL, 'COACH', 901, 1, 0),
(9202, 'golden_coach_empty', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000202', NULL, '教练空02', NULL, 'COACH', 901, 1, 0),
(9203, 'golden_coach_b50', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000203', NULL, '教练界03', NULL, 'COACH', 903, 1, 0),
(9204, 'golden_coach_b105', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000204', NULL, '教练界04', NULL, 'COACH', 904, 1, 0),
(9205, 'golden_coach_alert', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000205', NULL, '教练警05', NULL, 'COACH', 901, 1, 0),
(9206, 'golden_coach_disabled', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000206', NULL, '教练停06', NULL, 'COACH', 901, 0, 0),
(9301, 'golden_school_normal', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000301', NULL, '示范一校管理员', NULL, 'SCHOOL', 901, 1, 0),
(9302, 'golden_school_empty', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000302', NULL, '空校二管理员', NULL, 'SCHOOL', 902, 1, 0),
(9303, 'golden_school_b50', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000303', NULL, '边界三校管理员', NULL, 'SCHOOL', 903, 1, 0),
(9304, 'golden_school_b105', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000304', NULL, '大校四管理员', NULL, 'SCHOOL', 904, 1, 0),
(9305, 'golden_school_inactive', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000305', NULL, '停用五校管理员', NULL, 'SCHOOL', 905, 1, 0),
(9401, 'golden_admin_normal', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000401', NULL, '平台治理员01', NULL, 'ADMIN', NULL, 1, 0),
(9402, 'golden_admin_disabled', '$2a$10$syntheticPlaceholderHash00000000000000000000000000000', '10000000402', NULL, '停用治理员02', NULL, 'ADMIN', NULL, 0, 0);

-- Batch users for ~50-row (9451..9498) and >100-row (9501..9605) coach/school boundary tests
INSERT INTO `sys_user`
(`id`, `username`, `password`, `phone`, `email`, `nickname`, `avatar`, `role_code`, `school_id`, `status`, `token_version`)
WITH RECURSIVE seq50(n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM seq50 WHERE n < 48
)
SELECT 9450 + n,
       CONCAT('golden_stu_b50_', LPAD(n, 2, '0')),
       '$2a$10$syntheticPlaceholderHash00000000000000000000000000000',
       CONCAT('10000005', LPAD(n, 3, '0')),
       NULL,
       CONCAT('学员丙', LPAD(n, 2, '0')),
       NULL, 'STUDENT', 903, 1, 0
FROM seq50;

INSERT INTO `sys_user`
(`id`, `username`, `password`, `phone`, `email`, `nickname`, `avatar`, `role_code`, `school_id`, `status`, `token_version`)
WITH RECURSIVE seq105(n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM seq105 WHERE n < 105
)
SELECT 9500 + n,
       CONCAT('golden_stu_b105_', LPAD(n, 3, '0')),
       '$2a$10$syntheticPlaceholderHash00000000000000000000000000000',
       CONCAT('10000006', LPAD(n, 3, '0')),
       NULL,
       CONCAT('学员丁', LPAD(n, 3, '0')),
       NULL, 'STUDENT', 904, 1, 0
FROM seq105;

-- 3. Coaches
INSERT INTO `sys_coach` (`id`, `user_id`, `school_id`, `license_no`, `specialty`, `intro`) VALUES
(911, 9201, 901, 'COACH-SYNTH-911', '科目二/科目三', '合成正常教练'),
(912, 9202, 901, 'COACH-SYNTH-912', '科目二', '合成空学员教练'),
(913, 9203, 903, 'COACH-SYNTH-913', '科目二/科目三', '合成48学员边界教练'),
(914, 9204, 904, 'COACH-SYNTH-914', '科目二/科目三', '合成105学员边界教练'),
(915, 9205, 901, 'COACH-SYNTH-915', '科目三', '合成低评分告警教练'),
(916, 9206, 901, 'COACH-SYNTH-916', '科目二', '合成停用教练');

-- 4. Students
INSERT INTO `sys_student` (`id`, `user_id`, `school_id`, `coach_id`, `id_card_no`, `enroll_date`, `learning_stage`) VALUES
(9101, 9101, 901, 911, NULL, DATE_SUB(CURDATE(), INTERVAL 25 DAY), 2),
(9102, 9102, 901, 911, NULL, DATE_SUB(CURDATE(), INTERVAL 15 DAY), 1),
(9103, 9103, 901, 911, NULL, DATE_SUB(CURDATE(), INTERVAL 40 DAY), 2),
(9104, 9104, 901, 911, NULL, DATE_SUB(CURDATE(), INTERVAL 50 DAY), 3),
(9105, 9105, 901, 915, NULL, DATE_SUB(CURDATE(), INTERVAL 60 DAY), 1),
(9106, 9106, 901, 911, NULL, DATE_SUB(CURDATE(), INTERVAL 10 DAY), 1),
(9107, 9107, NULL, NULL, NULL, DATE_SUB(CURDATE(), INTERVAL 20 DAY), 1),
(9108, 9108, 901, NULL, NULL, DATE_SUB(CURDATE(), INTERVAL 22 DAY), 1);

INSERT INTO `sys_student` (`id`, `user_id`, `school_id`, `coach_id`, `id_card_no`, `enroll_date`, `learning_stage`)
WITH RECURSIVE seq50(n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM seq50 WHERE n < 48
)
SELECT 9450 + n, 9450 + n, 903, 913, NULL, DATE_SUB(CURDATE(), INTERVAL 20 DAY), 2 FROM seq50;

INSERT INTO `sys_student` (`id`, `user_id`, `school_id`, `coach_id`, `id_card_no`, `enroll_date`, `learning_stage`)
WITH RECURSIVE seq105(n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM seq105 WHERE n < 105
)
SELECT 9500 + n, 9500 + n, 904, 914, NULL, DATE_SUB(CURDATE(), INTERVAL 20 DAY), 2 FROM seq105;

-- 5. Synthetic Questions (90001..90110)
INSERT INTO `biz_question`
(`id`, `subject`, `q_type`, `title`, `option_a`, `option_b`, `option_c`, `option_d`, `answer`, `analysis`, `image_url`, `chapter`)
WITH RECURSIVE qseq(n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM qseq WHERE n < 110
)
SELECT 90000 + n,
       CASE WHEN n <= 90 THEN 1 ELSE 4 END,
       CASE WHEN n % 3 = 0 THEN 2 WHEN n % 5 = 0 THEN 3 ELSE 1 END,
       CONCAT('合成测试题目-', LPAD(n, 3, '0')),
       '选项A', '选项B', '选项C', '选项D',
       'A',
       '合成题库解析内容',
       NULL,
       CASE
         WHEN n <= 40 THEN '交通标志'
         WHEN n <= 75 THEN '安全法'
         WHEN n <= 90 THEN '记分规则'
         ELSE '安全文明驾驶'
       END
FROM qseq;

-- 6. Mock Exams
INSERT INTO `biz_mock_exam`
(`id`, `user_id`, `subject`, `score`, `total_count`, `correct_count`, `duration_sec`, `detail_json`, `create_time`)
VALUES
(90001, 9101, 1, 80, 100, 80, 900, '[{"questionId":90001,"correct":false},{"questionId":90041,"correct":false}]', DATE_SUB(NOW(), INTERVAL 20 DAY)),
(90002, 9101, 1, 84, 100, 84, 880, '[{"questionId":90002,"correct":false}]', DATE_SUB(NOW(), INTERVAL 12 DAY)),
(90003, 9101, 1, 92, 100, 92, 850, '[]', DATE_SUB(NOW(), INTERVAL 5 DAY)),
(90004, 9101, 1, 88, 100, 88, 860, '[{"questionId":90003,"correct":false}]', DATE_SUB(NOW(), INTERVAL 1 DAY)),
(90005, 9101, 4, 82, 50, 41, 600, '[{"questionId":90091,"correct":false}]', DATE_SUB(NOW(), INTERVAL 15 DAY)),
(90006, 9101, 4, 90, 50, 45, 580, '[]', DATE_SUB(NOW(), INTERVAL 2 DAY)),
(90007, 9103, 1, 84, 100, 84, 820, '[{"questionId":90004,"correct":false}]', DATE_SUB(NOW(), INTERVAL 3 DAY)),
(90008, 9104, 1, 82, 100, 82, 830, '[{"questionId":90005,"correct":false}]', DATE_SUB(NOW(), INTERVAL 3 DAY)),
(90009, 9105, 1, 56, 100, 56, 920, '[{"questionId":90001,"correct":false},{"questionId":90002,"correct":false}]', DATE_SUB(NOW(), INTERVAL 10 DAY)),
(90010, 9105, 1, 48, 100, 48, 950, '[{"questionId":90003,"correct":false}]', DATE_SUB(NOW(), INTERVAL 2 DAY)),
(90011, 9451, 1, 74, 100, 74, 900, '[{"questionId":90006,"correct":false}]', DATE_SUB(NOW(), INTERVAL 4 DAY)),
(90012, 9501, 1, 71, 100, 71, 910, '[{"questionId":90007,"correct":false}]', DATE_SUB(NOW(), INTERVAL 4 DAY));

-- 7. Wrong Book: 12 rows for 9101 (sub1), 9 rows for 9101 (sub4), 48 rows for 9103, 105 rows for 9104, 16 rows for 9105
INSERT INTO `biz_wrong_book`
(`user_id`, `question_id`, `wrong_count`, `last_wrong_answer`, `correct_answer`, `create_time`, `update_time`)
WITH RECURSIVE wb12(n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM wb12 WHERE n < 12
)
SELECT 9101, 90000 + n, 1 + (n % 2), 'B', 'A', DATE_SUB(NOW(), INTERVAL 5 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY) FROM wb12;

INSERT INTO `biz_wrong_book`
(`user_id`, `question_id`, `wrong_count`, `last_wrong_answer`, `correct_answer`, `create_time`, `update_time`)
WITH RECURSIVE wb9(n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM wb9 WHERE n < 9
)
SELECT 9101, 90090 + n, 1 + (n % 2), 'B', 'A', DATE_SUB(NOW(), INTERVAL 6 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY) FROM wb9;

INSERT INTO `biz_wrong_book`
(`user_id`, `question_id`, `wrong_count`, `last_wrong_answer`, `correct_answer`, `create_time`, `update_time`)
WITH RECURSIVE wb48(n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM wb48 WHERE n < 48
)
SELECT 9103, 90000 + n, 1, 'C', 'A', DATE_SUB(NOW(), INTERVAL 10 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY) FROM wb48;

INSERT INTO `biz_wrong_book`
(`user_id`, `question_id`, `wrong_count`, `last_wrong_answer`, `correct_answer`, `create_time`, `update_time`)
WITH RECURSIVE wb105(n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM wb105 WHERE n < 105
)
SELECT 9104, 90000 + n, 1 + (n % 2), 'D', 'A', DATE_SUB(NOW(), INTERVAL 12 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY) FROM wb105;

INSERT INTO `biz_wrong_book`
(`user_id`, `question_id`, `wrong_count`, `last_wrong_answer`, `correct_answer`, `create_time`, `update_time`)
WITH RECURSIVE wb16(n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM wb16 WHERE n < 16
)
SELECT 9105, 90000 + n, 2, 'B', 'A', DATE_SUB(NOW(), INTERVAL 7 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY) FROM wb16;

-- 8. Enrollments (normal + ~48 boundary + >90d stale alerts)
INSERT INTO `biz_enrollment`
(`id`, `school_id`, `applicant_name`, `phone`, `id_card`, `source`, `status`, `remark`, `handler_user_id`, `create_time`, `update_time`)
WITH RECURSIVE eseq(n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM eseq WHERE n < 40
)
SELECT 90000 + n,
       901,
       CONCAT('报名者甲', LPAD(n, 2, '0')),
       CONCAT('10000007', LPAD(n, 3, '0')),
       NULL,
       '线下门店',
       CASE WHEN n <= 10 THEN 'PENDING' WHEN n <= 35 THEN 'APPROVED' ELSE 'REJECTED' END,
       '合成正常报名',
       9301,
       DATE_SUB(NOW(), INTERVAL 15 DAY),
       DATE_SUB(NOW(), INTERVAL 14 DAY)
FROM eseq;

INSERT INTO `biz_enrollment`
(`id`, `school_id`, `applicant_name`, `phone`, `id_card`, `source`, `status`, `remark`, `handler_user_id`, `create_time`, `update_time`)
WITH RECURSIVE eb50(n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM eb50 WHERE n < 48
)
SELECT 90100 + n,
       903,
       CONCAT('报名者丙', LPAD(n, 2, '0')),
       CONCAT('10000008', LPAD(n, 3, '0')),
       NULL,
       '线上咨询',
       CASE WHEN n <= 20 THEN 'PENDING' WHEN n <= 40 THEN 'APPROVED' ELSE 'REJECTED' END,
       '合成48条边界报名',
       9303,
       DATE_SUB(NOW(), INTERVAL 10 DAY),
       DATE_SUB(NOW(), INTERVAL 9 DAY)
FROM eb50;

-- Stale enrollments (> 90 days old for alert evaluation)
INSERT INTO `biz_enrollment`
(`id`, `school_id`, `applicant_name`, `phone`, `id_card`, `source`, `status`, `remark`, `handler_user_id`, `create_time`, `update_time`)
WITH RECURSIVE estale(n) AS (
  SELECT 1 UNION ALL SELECT n + 1 FROM estale WHERE n < 14
)
SELECT 90200 + n,
       904,
       CONCAT('滞留报名者', LPAD(n, 2, '0')),
       CONCAT('10000009', LPAD(n, 3, '0')),
       NULL,
       '官网表单',
       'PENDING',
       '超过90天滞留告警样本',
       NULL,
       DATE_SUB(NOW(), INTERVAL 120 DAY),
       DATE_SUB(NOW(), INTERVAL 120 DAY)
FROM estale;

-- 9. Venue, Appointments, Trainings, Exam Registrations, Reviews
INSERT INTO `biz_exam_venue` (`id`, `name`, `address`, `phone`, `region`, `latitude`, `longitude`, `remark`) VALUES
(901, '合成考场一', '合成区考场路9号', '10000000991', '合成区', 30.500000, 114.300000, '合成考场');

INSERT INTO `biz_appointment` (`id`, `school_id`, `student_id`, `coach_id`, `subject_type`, `appointment_time`, `status`, `remark`) VALUES
(90001, 901, 9101, 911, 'SUBJECT2', DATE_SUB(NOW(), INTERVAL 3 DAY), 'COMPLETED', '合成完成预约'),
(90002, 901, 9105, 915, 'SUBJECT3', DATE_ADD(NOW(), INTERVAL 2 DAY), 'BOOKED', '合成待练车预约');

INSERT INTO `biz_training` (`id`, `appointment_id`, `school_id`, `student_id`, `coach_id`, `subject_type`, `training_date`, `check_in_time`, `duration_hours`, `content`, `score`) VALUES
(90001, 90001, 901, 9101, 911, 'SUBJECT2', DATE_SUB(CURDATE(), INTERVAL 3 DAY), DATE_SUB(NOW(), INTERVAL 3 DAY), 2.0, '倒车入库', 88);

INSERT INTO `biz_exam_registration` (`id`, `school_id`, `student_id`, `venue_id`, `exam_subject`, `exam_date`, `status`, `remark`) VALUES
(90001, 901, 9101, 901, 'SUBJECT2', DATE_SUB(CURDATE(), INTERVAL 1 DAY), 'APPROVED', '合成报考通过'),
(90002, 901, 9105, 901, 'SUBJECT1', DATE_SUB(CURDATE(), INTERVAL 2 DAY), 'REJECTED', '合成考试未通过');

INSERT INTO `biz_review` (`id`, `student_user_id`, `school_id`, `coach_id`, `school_stars`, `coach_stars`, `content`) VALUES
(90001, 9101, 901, 911, 5, 5, '合成好评样本'),
(90002, 9105, 901, 915, 3, 3, '合成低分告警样本');

-- 10. Synthetic biz_ai_agent_run rows for ADMIN_AI_GOVERNANCE
INSERT INTO `biz_ai_agent_run`
(`id`, `user_id`, `role_code`, `agent_type`, `title`, `request_json`, `result_json`, `tool_trace_json`, `status`, `degraded`, `summary`, `error_type`, `error_message`, `started_at`, `expires_at`, `completed_at`, `duration_ms`, `graph_id`)
VALUES
(90001, 9101, 'STUDENT', 'STUDENT_DRIVING', '科目一练习建议', '{"subject":1}', '{"delivery":"合成成功"}', '[]', 'SUCCEEDED', 0, '合成成功运行', NULL, NULL, DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), DATE_SUB(NOW(), INTERVAL 2 DAY), 1200, 'student_driving_graph'),
(90002, 9201, 'COACH', 'COACH_TEACHING', '学员风险盘点', '{"analysisType":"STUDENT_RISK_REVIEW"}', '{"delivery":"合成降级"}', '[]', 'DEGRADED', 1, '合成降级运行', 'MAX_ROUNDS', '触发轮次上限', DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_SUB(NOW(), INTERVAL 1 DAY), 4500, 'coach_teaching_graph'),
(90003, 9301, 'SCHOOL', 'SCHOOL_OPERATION', '运营健康盘点', '{"analysisType":"OPERATIONS_PULSE"}', NULL, '[]', 'FAILED', 1, '合成失败运行', 'TIMEOUT', '执行超时', DATE_SUB(NOW(), INTERVAL 12 HOUR), DATE_SUB(NOW(), INTERVAL 12 HOUR), DATE_SUB(NOW(), INTERVAL 12 HOUR), 40000, 'school_operation_graph');

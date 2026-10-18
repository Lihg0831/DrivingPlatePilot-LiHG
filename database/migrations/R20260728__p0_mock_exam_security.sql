-- P0 rollback for a code rollback. This removes server sessions and restores
-- the original non-unique lookup index. It intentionally keeps the answer
-- columns because the existing dump and entity contract already use them.
DROP TABLE IF EXISTS `biz_mock_exam_session`;
ALTER TABLE `biz_wrong_book`
    DROP INDEX `uk_user_question`,
    ADD INDEX `idx_user_question`(`user_id`, `question_id`);

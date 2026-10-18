-- P0 migration: wrong-book mapping/integrity and server-owned mock exam sessions.
-- Run with a MySQL account that can ALTER/CREATE tables. Take a backup first.
-- The procedure refuses to make correct_answer NOT NULL when a question cannot
-- be matched, and consolidates duplicate wrong-book rows before adding the key.

DROP PROCEDURE IF EXISTS `apply_p0_mock_exam_security`;
DELIMITER $$
CREATE PROCEDURE `apply_p0_mock_exam_security`()
BEGIN
    DECLARE column_count INT DEFAULT 0;
    DECLARE index_count INT DEFAULT 0;
    DECLARE missing_answer_count INT DEFAULT 0;

    SELECT COUNT(*) INTO column_count
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'biz_wrong_book'
      AND column_name = 'last_wrong_answer';
    IF column_count = 0 THEN
        ALTER TABLE `biz_wrong_book`
            ADD COLUMN `last_wrong_answer` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT NULL
            AFTER `wrong_count`;
    END IF;

    SELECT COUNT(*) INTO column_count
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'biz_wrong_book'
      AND column_name = 'correct_answer';
    IF column_count = 0 THEN
        ALTER TABLE `biz_wrong_book`
            ADD COLUMN `correct_answer` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT NULL
            AFTER `last_wrong_answer`;
    END IF;

    UPDATE `biz_wrong_book` wb
    INNER JOIN `biz_question` q ON q.id = wb.question_id
    SET wb.correct_answer = q.answer
    WHERE wb.correct_answer IS NULL OR wb.correct_answer = '';

    SELECT COUNT(*) INTO missing_answer_count
    FROM `biz_wrong_book`
    WHERE correct_answer IS NULL OR correct_answer = '';
    IF missing_answer_count > 0 THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'P0 migration stopped: biz_wrong_book rows have no matching question answer';
    END IF;

    ALTER TABLE `biz_wrong_book`
        MODIFY COLUMN `correct_answer` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL;

    SELECT COUNT(*) INTO index_count
    FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'biz_wrong_book'
      AND index_name = 'uk_user_question';
    IF index_count = 0 THEN
        CREATE TEMPORARY TABLE `p0_wrong_book_merge` AS
        SELECT user_id,
               question_id,
               MAX(id) AS keep_id,
               SUM(COALESCE(wrong_count, 1)) AS merged_wrong_count,
               MAX(update_time) AS latest_update_time
        FROM `biz_wrong_book`
        GROUP BY user_id, question_id
        HAVING COUNT(*) > 1;

        UPDATE `biz_wrong_book` wb
        INNER JOIN `p0_wrong_book_merge` d ON d.keep_id = wb.id
        SET wb.wrong_count = d.merged_wrong_count,
            wb.update_time = d.latest_update_time;

        DELETE wb
        FROM `biz_wrong_book` wb
        INNER JOIN `p0_wrong_book_merge` d
          ON d.user_id = wb.user_id AND d.question_id = wb.question_id
        WHERE wb.id <> d.keep_id;

        DROP TEMPORARY TABLE `p0_wrong_book_merge`;

        ALTER TABLE `biz_wrong_book`
            ADD UNIQUE INDEX `uk_user_question`(`user_id`, `question_id`);
    END IF;

    SELECT COUNT(*) INTO index_count
    FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'biz_wrong_book'
      AND index_name = 'idx_user_question';
    IF index_count > 0 THEN
        ALTER TABLE `biz_wrong_book` DROP INDEX `idx_user_question`;
    END IF;

    CREATE TABLE IF NOT EXISTS `biz_mock_exam_session` (
        `id` bigint NOT NULL AUTO_INCREMENT,
        `session_token` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
        `user_id` bigint NULL DEFAULT NULL,
        `subject` tinyint NOT NULL,
        `mode` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
        `question_ids_json` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL,
        `started_at` datetime NOT NULL,
        `expires_at` datetime NOT NULL,
        `status` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'ACTIVE',
        `submitted_at` datetime NULL DEFAULT NULL,
        `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
        PRIMARY KEY (`id`),
        UNIQUE KEY `uk_session_token` (`session_token`),
        KEY `idx_user_status` (`user_id`, `status`),
        KEY `idx_expire_status` (`expires_at`, `status`)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模拟考试服务端会话';
END$$
DELIMITER ;

CALL `apply_p0_mock_exam_security`();
DROP PROCEDURE IF EXISTS `apply_p0_mock_exam_security`;

-- Verification queries. They should return zero duplicate groups and show the
-- new unique/session indexes before application restart.
SELECT user_id, question_id, COUNT(*) AS row_count
FROM biz_wrong_book
GROUP BY user_id, question_id
HAVING COUNT(*) > 1;
SHOW INDEX FROM biz_wrong_book WHERE Key_name = 'uk_user_question';
SHOW INDEX FROM biz_mock_exam_session WHERE Key_name IN ('uk_session_token', 'idx_user_status', 'idx_expire_status');

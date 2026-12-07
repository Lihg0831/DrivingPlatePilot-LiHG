-- P1 business-consistency migration.
-- Scope: appointment conflict lookup and idempotent appointment->training rows.
-- Compatibility: existing duplicate appointment_id values are not deleted or
-- rewritten. The migration stops before ALTER so they can be reviewed first.

DROP PROCEDURE IF EXISTS `apply_p1_business_consistency`;
DELIMITER $$
CREATE PROCEDURE `apply_p1_business_consistency`()
BEGIN
    DECLARE duplicate_appointment_count INT DEFAULT 0;
    DECLARE index_count INT DEFAULT 0;

    SELECT COUNT(*) INTO duplicate_appointment_count
    FROM (
        SELECT appointment_id
        FROM `biz_training`
        WHERE appointment_id IS NOT NULL
        GROUP BY appointment_id
        HAVING COUNT(*) > 1
    ) duplicate_rows;

    IF duplicate_appointment_count > 0 THEN
        SIGNAL SQLSTATE '45000'
            SET MESSAGE_TEXT = 'P1 migration stopped: biz_training has duplicate appointment_id rows';
    END IF;

    SELECT COUNT(*) INTO index_count
    FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'biz_training'
      AND index_name = 'uk_training_appointment';
    IF index_count = 0 THEN
        ALTER TABLE `biz_training`
            ADD UNIQUE INDEX `uk_training_appointment` (`appointment_id`);
    END IF;

    SELECT COUNT(*) INTO index_count
    FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'biz_appointment'
      AND index_name = 'idx_student_time_status';
    IF index_count = 0 THEN
        ALTER TABLE `biz_appointment`
            ADD INDEX `idx_student_time_status` (`student_id`, `appointment_time`, `status`);
    END IF;

    SELECT COUNT(*) INTO index_count
    FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'biz_appointment'
      AND index_name = 'idx_time_status';
    IF index_count = 0 THEN
        ALTER TABLE `biz_appointment`
            ADD INDEX `idx_time_status` (`appointment_time`, `status`);
    END IF;
END$$
DELIMITER ;

CALL `apply_p1_business_consistency`();
DROP PROCEDURE IF EXISTS `apply_p1_business_consistency`;

-- Verification: both queries should return zero rows after migration.
SELECT appointment_id, COUNT(*) AS row_count
FROM biz_training
WHERE appointment_id IS NOT NULL
GROUP BY appointment_id
HAVING COUNT(*) > 1;
SHOW INDEX FROM biz_training WHERE Key_name = 'uk_training_appointment';
SHOW INDEX FROM biz_appointment WHERE Key_name IN ('idx_student_time_status', 'idx_time_status');

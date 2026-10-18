-- P1 rollback for a code rollback. Existing data is retained.
ALTER TABLE `biz_training`
    DROP INDEX `uk_training_appointment`;
ALTER TABLE `biz_appointment`
    DROP INDEX `idx_student_time_status`,
    DROP INDEX `idx_time_status`;

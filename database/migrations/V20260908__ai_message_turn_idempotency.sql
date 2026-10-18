-- Preflight: any returned row must be resolved before deployment. The ADD UNIQUE
-- KEY below is the failure strategy: MySQL rejects the migration if duplicate
-- non-null tuples remain, so the schema cannot be marked applied incorrectly.
SELECT `conversation_id`, `user_id`, `role_code`, `request_id`, `message_role`, COUNT(*) AS `duplicate_count`
FROM `biz_ai_message`
WHERE `request_id` IS NOT NULL
GROUP BY `conversation_id`, `user_id`, `role_code`, `request_id`, `message_role`
HAVING COUNT(*) > 1;

-- request_id IS NULL historical rows remain compatible because MySQL unique keys
-- permit multiple NULL values; only non-null logical turns are constrained.
ALTER TABLE `biz_ai_message`
    ADD UNIQUE KEY `uq_ai_message_turn_role`
        (`conversation_id`, `user_id`, `role_code`, `request_id`, `message_role`);

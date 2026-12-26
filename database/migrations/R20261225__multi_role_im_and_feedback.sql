-- Rollback script paired with V20261225__multi_role_im_and_feedback.sql
-- Reverses only objects created by V20261225 in reverse order.

DROP TABLE IF EXISTS `biz_platform_feedback_reply`;
DROP TABLE IF EXISTS `biz_platform_feedback`;
DROP TABLE IF EXISTS `biz_chat_message_reaction`;
DROP TABLE IF EXISTS `biz_chat_message`;
DROP TABLE IF EXISTS `biz_chat_participant`;
DROP TABLE IF EXISTS `biz_chat_conversation`;
DROP TABLE IF EXISTS `biz_chat_guest_session`;

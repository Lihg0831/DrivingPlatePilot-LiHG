-- SPEC-02A T2A-10 (FR-2A-11 / §14.1 / AC-2A-10):
-- Additive-only user-level JWT revocation version column on sys_user.
-- Historical tokens without `tv` claim are treated as version 0.

ALTER TABLE `sys_user`
  ADD COLUMN `token_version` int NOT NULL DEFAULT 0 COMMENT 'JWT用户级吊销版本号' AFTER `status`;

# Package 2: 工作台左下角个人卡片查看/编辑资料与修改密码 Implementation Plan

> **For agentic workers:** Execute task-by-task with strict TDD and zero regression on `MainLayout.test.js`.

**Goal:** 让所有已登录角色（`STUDENT` / `COACH` / `SCHOOL` / `ADMIN`）可通过点击工作台侧边栏左下角个人卡片查看与编辑本人白名单资料，并支持校验旧密码后安全修改密码（递增 `token_version` 吊销其他设备同时无感刷新本机 JWT）。

**Architecture:** 后端加性扩展 `UserProfileVO` 与 `AuthService.buildProfile`，新增 `UserProfileCommandService` 实现 `PUT /api/auth/me`（基于 `JsonNode` 严格角色白名单防批量赋值、`COACH`/`SCHOOL` 缓存驱逐）与 `PUT /api/auth/password`（BCrypt 校验 + `token_version` 递增 + `refreshLogin`）；前端新增 `UserProfileDialog.vue` 并在 `MainLayout.vue` 将 `.ws-user-card` 升级为可点击按钮（不新增侧边栏路由，100% 保持 4 组菜单契约）。

**Spec:** [2026-12-20-role-agents-alerts-zero-degradation-profile-design.md](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/docs/superpowers/specs/2026-12-20-role-agents-alerts-zero-degradation-profile-design.md) (§5.2, AC-PF-01, AC-PF-02, AC-REG-01)

## Review Focus
1. **防批量赋值与跨角色字段越权**：`PUT /api/auth/me` 传入 `roleCode`/`schoolId`/`status`/`tokenVersion`/`username`/`password`/`id`/`coachId`/`studentId` 或跨角色字段（如 `STUDENT` 传 `priceC1`/`licenseNo`）必须返回 `400 Bad Request`。
2. **身份证隐私脱敏**：`GET /api/auth/me` 仅返回 `idCardMasked`（如 `4201**********1234`），绝不返回完整明文身份证或密码哈希。
3. **修改密码吊销旧 Token**：错误旧密码或新旧密码一致返回 `400`；修改成功后 `token_version` 递增，旧 JWT 经 `JwtAuthFilter` 立即 401 失效，返回新 `LoginResponse`。
4. **菜单与布局不变量**：`MainLayout.test.js`（4 组菜单、`.nick` 顶栏文案、折叠态 Tooltip、移动端抽屉）全绿。

---

### Task 1: 后端 `UserProfileVO` 加性扩展与 `UserProfileCommandService` + `AuthController` 接口

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/UserProfileVO.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/dto/ChangePasswordRequest.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/AuthService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/service/UserProfileCommandService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/AuthController.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/service/UserProfileCommandServiceTest.java`

- [ ] Extend `UserProfileVO` additively (`avatar`, `createTime`, `schoolName`, `coachName`, `enrollDate`, `idCardMasked`, `coachLicenseNo`, `coachSpecialty`, `coachIntro`, `schoolProfile`).
- [ ] Populate new fields in `AuthService.buildProfile(SysUser)` including masked ID card (`maskIdCard`).
- [ ] Implement `UserProfileCommandService.updateMyProfile(SecurityUser, JsonNode)` with strict per-role allowlist validation, format checks (`phone`, `email`, `avatar`, `idCardNo`, `priceC1`, `priceC2`), and public school cache eviction on `COACH`/`SCHOOL`.
- [ ] Implement `UserProfileCommandService.changeMyPassword(SecurityUser, ChangePasswordRequest)` with BCrypt verification, `token_version` increment, and `authService.refreshLogin(userId)`.
- [ ] Wire `PUT /auth/me` and `PUT /auth/password` in `AuthController` with `@PreAuthorize("isAuthenticated()")`.
- [ ] Verify with comprehensive unit + MockMvc + `JwtAuthFilter` revocation tests in `UserProfileCommandServiceTest`.

### Task 2: 前端 API、Store、`UserProfileDialog.vue` 与 `MainLayout.vue` 集成

**Files:**
- Modify: `vue/src/api/auth.js`
- Modify: `vue/src/stores/user.js`
- Create: `vue/src/components/workspace/UserProfileDialog.vue`
- Modify: `vue/src/layout/MainLayout.vue`
- Test: `vue/src/components/workspace/UserProfileDialog.test.js`
- Modify: `vue/src/layout/MainLayout.test.js`

- [ ] Add `updateMyProfile` and `changeMyPassword` in `vue/src/api/auth.js`; add `setUser(profile)` in `vue/src/stores/user.js`.
- [ ] Build `UserProfileDialog.vue` with shadcn-vue `Dialog` + `Tabs` (`基本资料` / `修改密码`), role-specific sections (`STUDENT`/`COACH`/`SCHOOL`/`ADMIN`), inline validation, password visibility toggle, and Pinia store sync (`setUser` / `setAuth`).
- [ ] Upgrade `.ws-user-card` in `MainLayout.vue` to `<button data-testid="workspace-user-card">` (expanded & collapsed modes) with `<AvatarImage>` + `<AvatarFallback>` and mount `<UserProfileDialog>`.
- [ ] Verify `UserProfileDialog.test.js` + `MainLayout.test.js`.

### Task 3: 包 2 全量回归验证与合并交付

- [ ] Run full backend `mvn test` + `mvn package -DskipTests` and full frontend `vitest` + `npm run build`.
- [ ] Merge `feat/workspace-user-profile-and-password` into `main` (`--no-ff`) and push `origin`.

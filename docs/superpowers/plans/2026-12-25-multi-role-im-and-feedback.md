# Multi-Role WeChat-Style IM, Fixed Business Groups & Platform Feedback Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a Spring native WebSocket (one-time ticket) WeChat-style bidirectional communication system across Guest, Student, Coach, School, and Admin roles with fixed business groups, pinned group essence messages, driving business cards, dual-perspective quote-aware AI suggestions, and a structured platform feedback notification center.

**Architecture:** All mutating actions (send message, recall, reaction, essence pin, forward, group announcement, platform feedback) execute inside Spring `@Transactional` REST endpoints backed by 7 additive MySQL 8 (`utf8mb4_unicode_ci`) tables and broadcast real-time JSON frames over Spring native `TextWebSocketHandler` (`ChatRealtimeBroadcaster`). A unified `ChatIdentity(USER | GUEST)` model enforces the 5×5 role matrix server-side on every read/write/handshake; Redis is used when enabled with automatic thread-safe in-memory fallback for local development.

**Tech Stack:** Spring Boot 3.5.16, Java 17, `spring-boot-starter-websocket`, MyBatis-Plus 3.5.6, Flyway 11.7.2, MySQL 8 (`utf8mb4`), optional Redis 7, Spring AI (`HomeChatModelResolver`), Vue 3.5, Pinia 2.1, Tailwind CSS v4, Element Plus 2.7, Reka UI, Lucide Vue Next, Vitest 2.1.

**Spec:** [2026-12-25-multi-role-im-and-feedback-design.md](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/docs/superpowers/specs/2026-12-25-multi-role-im-and-feedback-design.md)

## Global Constraints

- Local development mode: the historical `-Xmx448m` container memory constraint is lifted for this feature, while keeping bounded thread pools, WS timeouts, and zero memory leaks.
- All communication permissions, target identities, business card payloads, and reply snapshots are derived strictly server-side from `SecurityUser` / validated `X-Guest-Token` and database relations; never trust client-supplied scope or quote copy.
- Never place JWT in WebSocket URLs or logs; WS auth uses 30-second one-time tickets (`POST /api/chat/ws-ticket`).
- Human-typed chat `TEXT` and platform feedback `content` are delivered verbatim (no forced phone masking on write); all system metadata, headers, business cards, logs, and LLM suggestion prompts must redact PII (`RoleAgentSensitiveDataPolicy.redactModelText`).
- Flyway migrations must be strictly additive-only (`V20261225__multi_role_im_and_feedback.sql`) with paired rollback (`R20261225__multi_role_im_and_feedback.sql`), verified on a real MySQL 8 temp DB.
- Keep `MainLayout.test.js` 4-group sidebar contract intact: mount `/app/messages` inside group `概览与智能`.
- Local Maven commands under `springboot/` must pass `-s ../.tools/maven-settings.xml` (never hardcode it in scripts/CI).
- Work on an isolated feature branch (`feat/multi-role-im-and-feedback`) from `main` with Chinese commit messages.

## Review Focus

1. **4-byte Unicode Emoji & ZWJ truncation**: Truncating message previews or `reply_snapshot_json` near 60/160 characters must slice by Unicode code points (`codePoints()`), never splitting UTF-16 surrogate pairs into corrupted glyphs (pinned in Task 5).
2. **Concurrent duplicate conversation / idempotent retry**: Simultaneous `POST /direct` or weak-network resend of the same `(conversation_id, client_msg_id)` must recover from unique-key conflict and return the existing record cleanly without HTTP 500 (pinned in Task 3 & Task 5).
3. **WS ticket replay & live session eviction on account disable**: Reusing a consumed WS ticket, using an expired ticket (>30s), or disabling a user via `UserCommandService.updateStatus(0)` while connected must reject handshake / immediately close active WebSocket sessions (pinned in Task 4).
4. **Late-joiner vs. pinned essence & departed member boundary**: A late-joining group member cannot query pre-join ordinary messages (`id <= joined_at_msg_id`) and is excluded from old messages' read-receipt denominator, yet CAN view and quote active pinned essence messages (`is_pinned_essence = 1`); a `READ_ONLY_LEFT` member cannot see any message or essence with `id > left_at_msg_id` (pinned in Task 5 & Task 6).
5. **Cross-school claim & appointment-end auto-freeze**: Claiming a guest inquiry when the logging-in student is already enrolled in another school must claim that thread directly as `READ_ONLY`; completing/cancelling the last active appointment (`BOOKED`/`CHECKED_IN`) with a non-bound same-school coach must automatically flip that temporary 1v1 chat to `READ_ONLY` (pinned in Task 2 & Task 3).

---

## File Structure Map

**Database (`database/migrations/`):**
- `V20261225__multi_role_im_and_feedback.sql` — 7 additive tables (`biz_chat_guest_session`, `biz_chat_conversation`, `biz_chat_participant`, `biz_chat_message`, `biz_chat_message_reaction`, `biz_platform_feedback`, `biz_platform_feedback_reply`)
- `R20261225__multi_role_im_and_feedback.sql` — reverse drop rollback

**Backend (`springboot/src/main/java/com/jiakao/ydt/`):**
- `chat/entity/` — 5 MyBatis-Plus entities matching `biz_chat_*`
- `chat/mapper/` — 5 MyBatis-Plus mappers + read/search SQL helpers
- `chat/model/` — `ChatIdentity`, `ParticipantType`, `ChatStickerCatalog`, `ChatWsFrame`, `ChatCardType`
- `chat/dto/` — Request/VO records for guest, conversations, messages, reactions, forward, search, read details, suggestions
- `chat/service/` — `ChatIdentityResolver`, `ChatGuestSessionService`, `ChatPermissionService`, `ChatForwardPolicy`, `ChatConversationService`, `ChatGroupSyncService`, `ChatMessageService`, `ChatContextSuggestionService`, `ChatStateStore` (Redis + local fallback)
- `chat/ws/` — `ChatWsConfig`, `ChatWsTicketService`, `ChatWsHandshakeInterceptor`, `ChatWsSessionRegistry`, `ChatWebSocketHandler`, `ChatRealtimeBroadcaster`
- `chat/event/` — `ChatRelationshipEvent` & `ChatRelationshipEventListener` (listens to enroll/coach/school/user-status/stage/appointment events)
- `chat/controller/` — `ChatGuestController`, `ChatConversationController`, `ChatMessageController`
- `feedback/` — `entity/` (`BizPlatformFeedback`, `BizPlatformFeedbackReply`), `mapper/`, `dto/`, `service/PlatformFeedbackService`, `controller/PlatformFeedbackController`
- Existing backend touchpoints: `pom.xml`, `SecurityConfig.java`, `AlertNotificationService.java`, `AppointmentCommandService.java`, `SchoolCommandService.java`, `UserCommandService.java`, `AuthService.java`, `StudentRosterController.java`, `ExamRegistrationCommandService.java`, `application.yml`, `deploy/nginx.conf`

**Frontend (`vue/src/`):**
- `api/chat.js`, `api/feedback.js`
- `features/chat/stickerCatalog.js`, `guestChatIdentity.js`, `useChatSocket.js`
- `stores/chat.js`
- `components/chat/` — `ChatWorkspace.vue`, `ChatConversationList.vue`, `ChatMessageStream.vue`, `ChatComposer.vue`, `ChatRightDrawer.vue`, `ChatBusinessCard.vue`, `ChatEmojiStickerPopover.vue`, `ChatForwardDialog.vue`, `GuestInquiryWidget.vue`, `PlatformFeedbackView.vue`
- `views/chat/MessagesPage.vue`
- Existing frontend touchpoints: `vite.config.js`, `router/routes.js`, `layout/MainLayout.vue`, `components/workspace/AlertCenterDrawer.vue`, `utils/labelMaps.js`, `views/HomePage.vue`, `components/home/SchoolDiscoverySection.vue`, `views/mock/WrongBook.vue`, `views/teaching/AppointmentList.vue`, `views/Login.vue`, `views/Register.vue`

---

### Task 1: Flyway Migration `V20261225`/`R20261225`, Entities & Mappers

**Files:**
- Create: `database/migrations/V20261225__multi_role_im_and_feedback.sql`
- Create: `database/migrations/R20261225__multi_role_im_and_feedback.sql`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/entity/BizChatGuestSession.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/entity/BizChatConversation.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/entity/BizChatParticipant.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/entity/BizChatMessage.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/entity/BizChatMessageReaction.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/feedback/entity/BizPlatformFeedback.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/feedback/entity/BizPlatformFeedbackReply.java`
- Create: 7 matching MyBatis-Plus `@Mapper` interfaces in `chat/mapper/` and `feedback/mapper/`
- Test: `springboot/src/test/java/com/jiakao/ydt/chat/ChatAndFeedbackMigrationContractTest.java`

**Interfaces:**
- Produces: MyBatis-Plus entities and mappers for all 7 tables matching Spec §7 columns/indexes exactly (including `joined_at_msg_id`, `left_at_msg_id`, `is_pinned_essence`, `pinned_essence_by`, `pinned_essence_at`, `uk_chat_part_conv_identity`, `uk_chat_msg_client_id`, `uk_chat_reaction_unique`).

- [ ] **Step 1: Write the failing migration contract test**

```java
class ChatAndFeedbackMigrationContractTest {
    @Test void forwardMigrationCreatesAllSevenUtf8mb4TablesAdditively() {
        // Assert V20261225 exists, creates all 7 tables with utf8mb4_unicode_ci,
        // includes joined_at_msg_id, left_at_msg_id, is_pinned_essence,
        // uk_chat_conv_relation, uk_chat_part_conv_identity, uk_chat_msg_client_id,
        // and contains no DROP TABLE / DROP COLUMN / TRUNCATE.
    }
    @Test void rollbackMigrationDropsOnlyV20261225TablesInReverseOrder() {
        // Assert R20261225 exists and drops all 7 tables with IF EXISTS.
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run (in `springboot/`): `mvn test -s ../.tools/maven-settings.xml -Dtest=ChatAndFeedbackMigrationContractTest`
Expected: FAIL because `V20261225__multi_role_im_and_feedback.sql` does not exist.

- [ ] **Step 3: Author `V20261225` and `R20261225` SQL + all 7 entities & mappers**

Implement exact DDL per Spec §7.1–§7.6 (`ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`; `user_id` and `guest_session_id` `NOT NULL DEFAULT 0` on `biz_chat_participant` and `biz_chat_message_reaction` so MySQL unique indexes never bypass NULL). Add `@TableName` entities and `BaseMapper<T>` interfaces.

- [ ] **Step 4: Run migration contract test to verify pass**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=ChatAndFeedbackMigrationContractTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add database/migrations/V20261225__multi_role_im_and_feedback.sql database/migrations/R20261225__multi_role_im_and_feedback.sql springboot/src/main/java/com/jiakao/ydt/chat/entity springboot/src/main/java/com/jiakao/ydt/chat/mapper springboot/src/main/java/com/jiakao/ydt/feedback/entity springboot/src/main/java/com/jiakao/ydt/feedback/mapper springboot/src/test/java/com/jiakao/ydt/chat/ChatAndFeedbackMigrationContractTest.java
git commit -m "feat(chat): 新增多角色实时通信与平台反馈增量迁移及实体映射"
```

---

### Task 2: Unified Identity, Guest Session & Claim, 5×5 Permission Matrix & Forward Policy

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/model/ParticipantType.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/model/ChatIdentity.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatStateStore.java` (Redis-backed with automatic thread-safe in-memory fallback)
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatIdentityResolver.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatGuestSessionService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatPermissionService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatForwardPolicy.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/chat/ChatPermissionAndGuestClaimTest.java`

**Interfaces:**
- Consumes: Task 1 mappers + existing `SysUserMapper`, `SysStudentMapper`, `SysCoachMapper`, `SysSchoolMapper`, `BizAppointmentMapper`.
- Produces:
  - `ChatIdentity.identityKey()` (`"USER:" + userId` or `"GUEST:" + guestSessionId`)
  - `ChatIdentityResolver.resolveRequired(HttpServletRequest)` (JWT `SecurityUser` or `X-Guest-Token` header)
  - `ChatGuestSessionService.createOrRenew(String existingToken, String clientIp)` -> `GuestSessionVO(guestToken, guestSessionId, displayName, expireTime)`
  - `ChatGuestSessionService.claimForStudent(SecurityUser studentUser, String guestToken)` -> `GuestClaimResultVO`
  - `ChatGuestSessionService.assertMessageRateLimit(Long guestSessionId, String clientIp)` (10/min)
  - `ChatPermissionService.assertCanStartDirect(ChatIdentity actor, Long targetUserId)`
  - `ChatPermissionService.assertCanSendMessage(ChatIdentity actor, BizChatConversation conv, BizChatParticipant self)`
  - `ChatPermissionService.assertCanStartGuestInquiry(ChatIdentity actor, Long schoolId, Long coachId)` -> resolved `SysSchool` + optional `SysCoach`
  - `ChatPermissionService.listReachableContacts(ChatIdentity actor)`
  - `ChatForwardPolicy.assertForwardable(ChatIdentity actor, BizChatMessage source, BizChatConversation targetConv)`

- [ ] **Step 1: Write failing unit tests covering 5×5 matrix, Review Focus #5 (cross-school claim & appointment temp chat), and forward whitelist**

```java
class ChatPermissionAndGuestClaimTest {
    @Test void deniesAllForbiddenRolePairsWith403() {
        // Guest->Student, Student->Student, Coach->OtherCoachStudent(no active appt),
        // Coach->OtherSchoolCoach, School->School, Student->Admin direct all throw BusinessException(403).
    }
    @Test void allowsStudentToNonBoundSameSchoolCoachOnlyWhenActiveAppointmentExists() {
        // BOOKED/CHECKED_IN -> allowed; only COMPLETED/CANCELLED -> 403.
    }
    @Test void guestClaimByEnrolledStudentMarksOtherSchoolInquiriesReadOnly() {
        // Enrolled in School A claims guest chats with School A (upgraded ACTIVE DIRECT)
        // and School B (claimed as READ_ONLY with system tip); non-STUDENT claim rejected 403.
    }
    @Test void forwardPolicyAllowsTextStickerWrongQuestionAndSchoolInquiryToOwnSchoolOnly() {
        // Denies CARD_APPOINTMENT, CARD_ENROLL_INVITE, SYSTEM_TIP, recalled messages with 403.
    }
    @Test void guestRateLimitRejectsEleventhMessageWithinOneMinute() {}
}
```

- [ ] **Step 2: Run test to verify failure**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=ChatPermissionAndGuestClaimTest`
Expected: FAIL (classes not found).

- [ ] **Step 3: Implement `ChatStateStore`, `ChatIdentity`, `ChatIdentityResolver`, `ChatGuestSessionService`, `ChatPermissionService`, `ChatForwardPolicy`**

Ensure `ChatStateStore` injects `ObjectProvider<StringRedisTemplate>` and falls back transparently to bounded `ConcurrentHashMap` when Redis is unavailable or `spring.cache.type=simple`. `ChatGuestSessionService` hashes tokens with `SHA-256` (never storing raw token), enforces max 5 active school inquiries per guest, and handles `STUDENT`-only claim per Spec §5.4. `ChatPermissionService` enforces the exact Spec §5.2 matrix including active-appointment check (`status IN ('BOOKED','CHECKED_IN')`) and `sys_school.status == 1` only for school-level/enrollment paths (not blocking ongoing coach↔student training).

- [ ] **Step 4: Run tests to verify pass**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=ChatPermissionAndGuestClaimTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add springboot/src/main/java/com/jiakao/ydt/chat/model springboot/src/main/java/com/jiakao/ydt/chat/service springboot/src/test/java/com/jiakao/ydt/chat/ChatPermissionAndGuestClaimTest.java
git commit -m "feat(chat): 实现统一身份解析、游客认领、五角色权限矩阵与转发白名单"
```

---

### Task 3: Conversation Lifecycle, Fixed Business Group Auto-Sync & Domain Event Hooks

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/event/ChatRelationshipEvent.java` (sealed/enum event for `SCHOOL_CREATED`, `SCHOOL_STATUS_CHANGED`, `COACH_CREATED`, `STUDENT_STAGE_CHANGED`, `USER_STATUS_CHANGED`, `APPOINTMENT_CHANGED`)
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatConversationService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatGroupSyncService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/event/ChatRelationshipEventListener.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/SchoolCommandService.java` (publish `SCHOOL_CREATED` / `SCHOOL_STATUS_CHANGED`)
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/UserCommandService.java` (publish `COACH_CREATED` / `USER_STATUS_CHANGED`)
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/AuthService.java` (publish `COACH_CREATED` / `SCHOOL_CREATED`)
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/AppointmentCommandService.java` (publish `APPOINTMENT_CHANGED`)
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/ExamRegistrationCommandService.java` (publish `STUDENT_STAGE_CHANGED` when advancing to stage 5)
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/StudentRosterController.java` (publish `STUDENT_STAGE_CHANGED`)
- Test: `springboot/src/test/java/com/jiakao/ydt/chat/ChatGroupSyncAndLifecycleTest.java`

**Interfaces:**
- Consumes: Task 1 mappers, Task 2 `ChatPermissionService` & `ChatIdentity`, existing `StudentCoachAssignedEvent`.
- Produces:
  - `ChatConversationService.openOrGetDirect(ChatIdentity actor, Long targetUserId)` -> `ChatConversationVO` (recovers cleanly on `DuplicateKeyException` via `relation_key`)
  - `ChatConversationService.openOrGetGuestInquiry(ChatIdentity actor, Long schoolId, Long coachId, boolean sendContextCard)` -> `ChatConversationVO`
  - `ChatConversationService.listMyConversations(ChatIdentity actor)` -> `List<ChatConversationVO>` (triggers idempotent `syncForIdentity`)
  - `ChatConversationService.updateSettings(ChatIdentity actor, Long convId, Boolean pinned, Boolean muted)`
  - `ChatGroupSyncService.syncSchoolCoachGroup(Long schoolId)`, `syncCoachStudentGroup(Long coachId)`, `onStudentEnrolled(Long studentUserId, Long schoolId, Long coachId)`, `onAppointmentStatusChanged(Long studentId, Long coachId)`, `onUserStatusChanged(Long userId, int status)`, `onSchoolStatusChanged(Long schoolId, int status)`, `onStudentStageChanged(Long studentId, int newStage)`

- [ ] **Step 1: Write failing tests covering fixed group sync, Review Focus #2 (concurrent `relation_key` recovery) & Review Focus #5 (enroll freezes other schools, appointment completion freezes temp 1v1, stage 5->4 rejoins with fresh `joined_at_msg_id`, school disable blast radius)**

```java
class ChatGroupSyncAndLifecycleTest {
    @Test void openOrGetDirectRecoversIdempotentlyOnDuplicateRelationKey() {}
    @Test void studentEnrollJoinsCoachGroupWithCurrentMsgWatermarkAndFreezesOtherSchoolChats() {}
    @Test void completingLastActiveAppointmentWithNonBoundCoachFreezesTemp1v1ToReadOnly() {}
    @Test void studentGraduationMarksReadOnlyLeftAndStageRevertRejoinsWithNewJoinedAtMsgId() {}
    @Test void disablingSchoolFreezesSchoolAccountChatsAndGroupOnlyKeepingCoachStudentActive() {}
}
```

- [ ] **Step 2: Run test to verify failure**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=ChatGroupSyncAndLifecycleTest`
Expected: FAIL.

- [ ] **Step 3: Implement `ChatConversationService`, `ChatGroupSyncService`, `ChatRelationshipEvent`, listener, and non-blocking event hooks in existing services**

All event publishers on existing services must preserve backwards-compatible constructors (optional `ApplicationEventPublisher`) so zero existing unit tests break, and listeners must catch/log exceptions so chat sync never rolls back core teaching/enrollment transactions.

- [ ] **Step 4: Run new tests + affected existing tests (`AppointmentCommandServiceTest`, `UserCommandServiceTest`, `StudentPortalServiceTest` if present)**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=ChatGroupSyncAndLifecycleTest,AppointmentCommandServiceTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add springboot/src/main/java/com/jiakao/ydt/chat springboot/src/main/java/com/jiakao/ydt/service springboot/src/main/java/com/jiakao/ydt/controller/StudentRosterController.java springboot/src/test/java/com/jiakao/ydt/chat/ChatGroupSyncAndLifecycleTest.java
git commit -m "feat(chat): 实现会话管理、固定业务群自动同步与关系变更事件钩子"
```

---

### Task 4: Spring Native WebSocket, One-Time Ticket Auth, Presence & Proxy Wiring

**Files:**
- Modify: `springboot/pom.xml` (add `spring-boot-starter-websocket`)
- Modify: `springboot/src/main/java/com/jiakao/ydt/config/SecurityConfig.java` (permit `/ws/chat`, `/chat/guest/session`, `/chat/ws-ticket`, `/chat/conversations/**`, `/chat/messages/**` where `ChatIdentityResolver` handles JWT or `X-Guest-Token`, while strictly rejecting missing/invalid identity with 401 inside controller/resolver; keep all other endpoints strictly authenticated)
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/model/ChatWsFrame.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/ws/ChatWsTicketService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/ws/ChatWsHandshakeInterceptor.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/ws/ChatWsSessionRegistry.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/ws/ChatRealtimeBroadcaster.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/ws/ChatWebSocketHandler.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/ws/ChatWsConfig.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/controller/ChatGuestController.java` (`POST /chat/guest/session`, `POST /chat/guest/claim`, `POST /chat/ws-ticket`)
- Modify: `vue/vite.config.js` (add `/api/ws` proxy with `ws: true`)
- Modify: `deploy/nginx.conf` (add `location = /api/ws/chat` with `Upgrade` & `Connection "upgrade"` headers)
- Test: `springboot/src/test/java/com/jiakao/ydt/chat/ChatWebSocketTicketAndRegistryTest.java`

**Interfaces:**
- Consumes: Task 2 `ChatIdentity`, `ChatStateStore`, `ChatIdentityResolver`, `ChatGuestSessionService`.
- Produces:
  - `ChatWsTicketService.issueTicket(ChatIdentity identity)` -> `WsTicketVO(ticket, 30, "/api/ws/chat")`
  - `ChatWsTicketService.consumeTicket(String ticket)` -> `Optional<ChatIdentity>` (atomic one-time consume)
  - `ChatWsSessionRegistry.isOnline(String identityKey)`, `evictIdentity(String identityKey, CloseStatus)`
  - `ChatRealtimeBroadcaster.sendToIdentity(String identityKey, ChatWsFrame frame)`, `broadcastToConversation(Long convId, ChatWsFrame frame, Set<String> activeIdentityKeys)`

- [ ] **Step 1: Write failing tests covering Review Focus #3 (ticket one-time replay rejection, 30s expiry, multi-tab delivery, 10s offline grace, immediate eviction when user disabled, `PING`/`PONG` and `TYPING` frames)**

```java
class ChatWebSocketTicketAndRegistryTest {
    @Test void oneTimeTicketSucceedsOnceAndRejectsReplayOrExpiry() {}
    @Test void handshakeInterceptorRejectsMissingOrInvalidTicket() {}
    @Test void registrySupportsMultiTabBroadcastAndImmediateEvictionOnUserDisable() {}
    @Test void handlerRespondsToPingAndRelaysTypingOnlyToAuthorizedMembers() {}
}
```

- [ ] **Step 2: Run test to verify failure**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=ChatWebSocketTicketAndRegistryTest`
Expected: FAIL.

- [ ] **Step 3: Add `spring-boot-starter-websocket` dependency and implement WS stack + SecurityConfig + proxy configs**

Wire `ChatGroupSyncService.onUserStatusChanged(userId, 0)` and `onSchoolStatusChanged(schoolId, 0)` to invoke `ChatWsSessionRegistry.evictIdentity(...)`. Ensure `SecurityConfig` existing security tests (including `AuthRegisterSecurityTest` and unauthorized handling) stay 100% green. Note: for guest-accessible `/chat/**` routes, keep `permitAll()` ONLY on `/ws/chat`, `/chat/guest/session`, `/chat/ws-ticket`, and guest-capable chat endpoints that invoke `ChatIdentityResolver.resolveRequired(request)` as their first line (returning 401 when neither valid JWT nor valid `X-Guest-Token` is present); keep `/chat/guest/claim`, `/chat/contacts`, `/chat/conversations/direct`, `/chat/messages/*/forward`, `/chat/conversations/*/announcement`, `/chat/messages/*/essence/toggle`, and `/feedback/**` strictly `.authenticated()` in Spring Security!

- [ ] **Step 4: Run WS tests + SecurityConfig tests**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=ChatWebSocketTicketAndRegistryTest,AuthRegisterSecurityTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add springboot/pom.xml springboot/src/main/java/com/jiakao/ydt/config/SecurityConfig.java springboot/src/main/java/com/jiakao/ydt/chat vue/vite.config.js deploy/nginx.conf springboot/src/test/java/com/jiakao/ydt/chat/ChatWebSocketTicketAndRegistryTest.java
git commit -m "feat(chat): 接入 Spring 原生 WebSocket、一次性 Ticket 鉴权与在线会话注册表"
```

---

### Task 5: Core Messaging, Unicode Safe Truncation, Stickers, Quoting, Recall, Reactions, Mentions, Read Receipts, Search & Forwarding

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/model/ChatStickerCatalog.java` (24 whitelisted stickers across `driving_pack` and `daily_pack` + 6 whitelisted reaction emojis)
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatMessageService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/controller/ChatConversationController.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/controller/ChatMessageController.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/dto/*.java` (concise DTO/VO records)
- Test: `springboot/src/test/java/com/jiakao/ydt/chat/ChatMessageRichFeaturesTest.java`

**Interfaces:**
- Consumes: Tasks 1–4 (`ChatPermissionService`, `ChatForwardPolicy`, `ChatConversationService`, `ChatRealtimeBroadcaster`, mappers).
- Produces:
  - `ChatMessageService.sendMessage(ChatIdentity actor, Long convId, SendMessageRequest req)` -> `ChatMessageVO` (idempotent on `clientMsgId`)
  - `ChatMessageService.listMessages(ChatIdentity actor, Long convId, Long beforeId, Long afterId, int limit)`
  - `ChatMessageService.listMessagesAround(ChatIdentity actor, Long convId, Long targetMsgId, int radius)`
  - `ChatMessageService.searchMessages(ChatIdentity actor, Long convId, String keyword, Long senderUserId, boolean cardsOnly, int limit)`
  - `ChatMessageService.recallMessage(ChatIdentity actor, Long msgId)`
  - `ChatMessageService.toggleReaction(ChatIdentity actor, Long msgId, String emojiCode)` -> `List<ReactionSummaryVO>`
  - `ChatMessageService.markRead(ChatIdentity actor, Long convId, Long lastReadMsgId)` -> `ReadReceiptVO`
  - `ChatMessageService.getGroupReadDetails(ChatIdentity actor, Long msgId)` -> `GroupReadDetailVO`
  - `ChatMessageService.forwardMessage(ChatIdentity actor, Long msgId, List<Long> targetConvIds)`
  - `ChatMessageService.truncateCodePoints(String raw, int maxCodePoints)` (static utility)

- [ ] **Step 1: Write failing tests covering Review Focus #1 (4-byte Emoji truncation), #2 (idempotent `clientMsgId`), #4 (late-joiner visibility + read-receipt denominator + `READ_ONLY_LEFT` ceiling), quote verification & recall sync, owner-only `@all`, reactions, and verbatim human text**

```java
class ChatMessageRichFeaturesTest {
    @Test void truncateCodePointsNeverSplitsFourByteEmojiSurrogatePairs() {
        // String of 65 "🚗" chars -> truncated cleanly to 60 valid codepoints + "…", zero unpaired surrogates.
    }
    @Test void duplicateClientMsgIdReturnsExistingMessageIdempotently() {}
    @Test void sendTextDeliversHumanTypedPhoneVerbatimWhileRejectingCrossConvQuote() {}
    @Test void recallWithinTwoMinutesUpdatesFlagClearsEssenceAndMarksQuotedRepliesRecalled() {}
    @Test void recallAfterTwoMinutesRejectedWith400() {}
    @Test void mentionAllRestrictedToGroupOwnerAndIncrementsMentionUnreadCount() {}
    @Test void lateJoinerExcludedFromPreJoinHistoryAndOldMessageReadReceiptDenominator() {}
    @Test void departedMemberStrictlyCappedAtLeftAtMsgIdAcrossListSearchAndAround() {}
    @Test void toggleReactionAddsAndRemovesAndRejectsNonWhitelistedEmoji() {}
    @Test void stickerRejectsArbitraryUrlsOutsideStickerCatalog() {}
}
```

- [ ] **Step 2: Run test to verify failure**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=ChatMessageRichFeaturesTest`
Expected: FAIL.

- [ ] **Step 3: Implement `ChatStickerCatalog`, `ChatMessageService`, DTOs, `ChatConversationController`, and `ChatMessageController`**

Implement `ChatMessageService` cleanly (delegate WS broadcasting after persistence; wire `ChatWebSocketHandler`'s `MARK_READ` frame to `ChatMessageService.markRead`). Verify `replyToMsgId` visibility rule: `replyMsg.conversationId == convId && !replyMsg.recalled && (replyMsg.id > self.joinedAtMsgId || (self.isActive() && replyMsg.isPinnedEssence == 1)) && (self.leftAtMsgId == null || replyMsg.id <= self.leftAtMsgId)`.

- [ ] **Step 4: Run test to verify pass**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=ChatMessageRichFeaturesTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add springboot/src/main/java/com/jiakao/ydt/chat springboot/src/test/java/com/jiakao/ydt/chat/ChatMessageRichFeaturesTest.java
git commit -m "feat(chat): 实现核心消息收发、表情包白名单、引用撤回、表态、已读统计与检索转发"
```

---

### Task 6: Group Announcement & Pinned Group Essence Messages

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatGroupGovernanceService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/chat/controller/ChatConversationController.java` (`PUT /{id}/announcement`, `GET /{id}/essences`, `GET /{id}/members`)
- Modify: `springboot/src/main/java/com/jiakao/ydt/chat/controller/ChatMessageController.java` (`POST /messages/{msgId}/essence/toggle`)
- Test: `springboot/src/test/java/com/jiakao/ydt/chat/ChatGroupEssenceAndAnnouncementTest.java`

**Interfaces:**
- Consumes: Task 1 mappers, Task 4 `ChatRealtimeBroadcaster`, Task 5 `ChatMessageService`.
- Produces:
  - `ChatGroupGovernanceService.updateAnnouncement(ChatIdentity actor, Long convId, String announcement)`
  - `ChatGroupGovernanceService.togglePinnedEssence(ChatIdentity actor, Long msgId)` -> `PinnedEssenceToggleVO`
  - `ChatGroupGovernanceService.listPinnedEssences(ChatIdentity actor, Long convId)` -> `List<ChatMessageVO>`
  - `ChatGroupGovernanceService.listGroupMembers(ChatIdentity actor, Long convId)` -> `List<ChatMemberVO>`

- [ ] **Step 1: Write failing tests covering Review Focus #4 (coach pins own message as essence, max 5 limit, non-owner/other-sender rejected 403, late-joining student sees and can quote essence, departed student capped at `left_at_msg_id`, recall auto-unpins essence)**

```java
class ChatGroupEssenceAndAnnouncementTest {
    @Test void ownerCanPinOwnMessageUpToFiveAndBroadcastsConvUpdated() {}
    @Test void rejectsPinningOtherMembersMessageOrSystemTipOrSixthEssence() {}
    @Test void lateJoinerSeesAllActivePinnedEssencesAndCanQuoteThem() {}
    @Test void departedReadOnlyMemberSeesOnlyEssencesAtOrBeforeLeftAtMsgId() {}
    @Test void updateAnnouncementAllowedOnlyForGroupOwner() {}
}
```

- [ ] **Step 2: Run test to verify failure**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=ChatGroupEssenceAndAnnouncementTest`
Expected: FAIL.

- [ ] **Step 3: Implement `ChatGroupGovernanceService` and controller endpoints**

Ensure `togglePinnedEssence` checks: group conv + `memberRole == OWNER` + `msg.senderUserId == actor.userId` + `!msg.recalled` + `msg.msgType != SYSTEM_TIP` + current pinned count `< 5` when enabling. Broadcast `CONV_UPDATED` to active members on both announcement update and essence toggle.

- [ ] **Step 4: Run test to verify pass**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=ChatGroupEssenceAndAnnouncementTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add springboot/src/main/java/com/jiakao/ydt/chat springboot/src/test/java/com/jiakao/ydt/chat/ChatGroupEssenceAndAnnouncementTest.java
git commit -m "feat(chat): 实现固定业务群公告与群主置顶群精华消息机制"
```

---

### Task 7: Server-Verified Driving Business Cards & Dual-Perspective Quote-Aware Context Suggestions

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatBusinessCardService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatContextSuggestionService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatMessageService.java` (delegate `CARD_*` payload assembly to `ChatBusinessCardService`)
- Modify: `springboot/src/main/java/com/jiakao/ydt/chat/controller/ChatConversationController.java` (`POST /{id}/suggestions`)
- Test: `springboot/src/test/java/com/jiakao/ydt/chat/ChatBusinessCardAndSuggestionTest.java`

**Interfaces:**
- Consumes: `SysSchoolMapper`, `SysCoachMapper`, `BizQuestionMapper`, `BizAppointmentMapper`, `HomeChatModelResolver`, `RoleAgentSensitiveDataPolicy`, `ChatMessageService`.
- Produces:
  - `ChatBusinessCardService.buildCardPayload(ChatIdentity actor, BizChatConversation conv, String msgType, Map<String, Object> refParams)` -> `{payloadJson, previewText}`
  - `ChatContextSuggestionService.suggest(ChatIdentity actor, Long convId, Long replyToMsgId)` -> `ChatSuggestionsVO(perspective, source, suggestions)` (`perspective`: `ASKER | RESPONDER | GROUP`, `source`: `COLD_START | RULE | LLM`)

- [ ] **Step 1: Write failing tests for all 4 business cards (anti-spoofing) and suggestion engine (cold start, quote-aware, dual-perspective, 3s timeout / LLM error graceful fallback, PII redaction before LLM)**

```java
class ChatBusinessCardAndSuggestionTest {
    @Test void schoolInquiryCardWithCoachBuildsCoachAttributionFromDb() {}
    @Test void wrongQuestionCardAndAppointmentCardRejectUnauthorizedOrMissingIds() {}
    @Test void enrollInviteCardRestrictedToSchoolInGuestOrUnenrolledConv() {}
    @Test void coldStartReturnsRolePairQuestionsWithZeroLlmCalls() {}
    @Test void suggestionPromptRedactsPhoneAndIdCardBeforeCallingModelAndFallsBackOnTimeout() {}
    @Test void replyToMsgIdAnchorsQuoteSpecificSuggestionsForAskerAndResponder() {}
}
```

- [ ] **Step 2: Run test to verify failure**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=ChatBusinessCardAndSuggestionTest`
Expected: FAIL.

- [ ] **Step 3: Implement `ChatBusinessCardService` and `ChatContextSuggestionService`**

Mirror `HomeChatSuggestionService`'s bounded `ThreadPoolExecutor` (core 4, max 8, queue 64, daemon threads, `@PreDestroy` shutdown), 3-second hard `Future.get` timeout, 0 retries, `RoleAgentSensitiveDataPolicy.redactModelText` on every message snippet passed to LLM, and deterministic rule fallback returning 3 clean Chinese suggestions. For `SCHOOL` responder perspective, inject only public DB fields (`shortName`, `priceC1`, `priceC2`, `workHours`, `address`) so the model drafts accurate replies without hallucinating prices.

- [ ] **Step 4: Run test to verify pass**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=ChatBusinessCardAndSuggestionTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add springboot/src/main/java/com/jiakao/ydt/chat springboot/src/test/java/com/jiakao/ydt/chat/ChatBusinessCardAndSuggestionTest.java
git commit -m "feat(chat): 实现四类防伪造驾考业务卡片与双视角引用感知上下文推荐引擎"
```

---

### Task 8: Platform Personalized Feedback Notifications & Alert Center Integration

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/feedback/dto/*.java` (`FeedbackCreateRequest`, `FeedbackReplyRequest`, `FeedbackDetailVO`, `FeedbackSummaryVO`, `FeedbackCategoryCatalog`)
- Create: `springboot/src/main/java/com/jiakao/ydt/feedback/service/PlatformFeedbackService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/feedback/controller/PlatformFeedbackController.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/alert/service/AlertNotificationService.java` (add `TYPE_PLATFORM_FEEDBACK = "PLATFORM_FEEDBACK"` and `publishPlatformFeedbackAlert(recipientUserId, recipientRole, senderUserId, senderRole, schoolId, title, content, actionPath, severity)`)
- Test: `springboot/src/test/java/com/jiakao/ydt/feedback/PlatformFeedbackServiceTest.java`

**Interfaces:**
- Consumes: Task 1 feedback mappers, Task 4 `ChatRealtimeBroadcaster`, existing `AlertNotificationService`, `SysStudentMapper`/`SysCoachMapper`/`SysSchoolMapper`/`SysUserMapper`.
- Produces:
  - `POST /api/feedback`, `GET /api/feedback/my`, `GET /api/feedback/admin`, `GET /api/feedback/{id}`, `POST /api/feedback/{id}/replies`, `PATCH /api/feedback/{id}/resolve`, `GET /api/feedback/unread-count`

- [ ] **Step 1: Write failing tests covering role-specific categories, redacted profile snapshot, state transitions (`SUBMITTED -> IN_PROGRESS -> REPLIED -> RESOLVED` + submitter follow-up reopening to `IN_PROGRESS`), admin inbox isolation, and dual AlertSseHub + WS `FEEDBACK_NOTIFY` push**

```java
class PlatformFeedbackServiceTest {
    @Test void submitterCreatesFeedbackWithRoleCategoryAndRedactedProfileSnapshotAndNotifiesAdmins() {}
    @Test void adminRejectedFromSubmittingOwnFeedbackAndNonOwnerRejectedFromViewingOthers() {}
    @Test void adminReplyTransitionsStatusAndNotifiesSubmitterViaAlertAndWebSocket() {}
    @Test void submitterFollowUpReopensRepliedFeedbackToInProgressAndResolveClosesIt() {}
}
```

- [ ] **Step 2: Run test to verify failure**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=PlatformFeedbackServiceTest`
Expected: FAIL.

- [ ] **Step 3: Implement `PlatformFeedbackService`, `PlatformFeedbackController`, and additive `AlertNotificationService.publishPlatformFeedbackAlert`**

Keep `AlertNotificationService` existing constructors and tests 100% intact. Ensure `context_snapshot_json` includes only non-PII facts (role label, school short name, learning stage / specialty / active student count) and never `phone` or `id_card_no`, while preserving user-typed `content` verbatim.

- [ ] **Step 4: Run feedback & alert tests**

Run: `mvn test -s ../.tools/maven-settings.xml -Dtest=PlatformFeedbackServiceTest,AlertNotificationAndSseTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add springboot/src/main/java/com/jiakao/ydt/feedback springboot/src/main/java/com/jiakao/ydt/alert/service/AlertNotificationService.java springboot/src/test/java/com/jiakao/ydt/feedback/PlatformFeedbackServiceTest.java
git commit -m "feat(feedback): 实现平台个人化通知反馈闭环并与站内实时提醒中心联动"
```

---

### Task 9: Frontend Chat API, Sticker Catalog, Guest Identity, WebSocket Client & Pinia Store

**Files:**
- Create: `vue/src/api/chat.js`
- Create: `vue/src/api/feedback.js`
- Create: `vue/src/features/chat/stickerCatalog.js` (~150 native grouped Unicode emojis + 24 inline SVG stickers in `driving_pack` & `daily_pack` + 6 reaction emojis)
- Create: `vue/src/features/chat/guestChatIdentity.js` (`localStorage` key `ydt.chat.guest.v1`)
- Create: `vue/src/features/chat/useChatSocket.js` (fetches WS ticket, opens native `WebSocket`, 25s `PING`, exponential backoff 2s–30s reconnect, triggers `onReconnect` for `afterId` catch-up)
- Create: `vue/src/stores/chat.js` (Pinia store managing conversations, messages map, essences map, unread/mention/feedback counts, online presence set, typing indicators, active quote draft, suggestions, WS event dispatch)
- Test: `vue/src/features/chat/chatCore.test.js`

**Interfaces:**
- Consumes: `vue/src/api/request.js`, `vue/src/stores/user.js`, backend endpoints from Tasks 4–8.
- Produces: `useChatStore()` (`connect()`, `disconnect()`, `loadConversations()`, `selectConversation(id)`, `sendMessage(...)`, `recallMessage(msgId)`, `toggleReaction(...)`, `toggleEssence(msgId)`, `loadSuggestions(convId, replyToMsgId)`, `claimGuestIfNeeded()`, `totalUnreadBadge`).

- [ ] **Step 1: Write failing Vitest tests for sticker catalog integrity, WS ticket reconnect & frame dispatch, and store unread/mention/essence/quote state updates**

```js
describe('chat frontend core', () => {
  it('exposes 24 valid stickers matching backend pack/code keys and 6 reaction emojis', () => {})
  it('requests fresh one-time ticket on connect and dispatches MSG_NEW/MSG_RECALLED/READ_RECEIPT/FEEDBACK_NOTIFY', async () => {})
  it('handles guest identity persistence and skips unauthorized redirect on guest headers', async () => {})
})
```

- [ ] **Step 2: Run test to verify failure**

Run (in `vue/`): `npx vitest run src/features/chat/chatCore.test.js`
Expected: FAIL.

- [ ] **Step 3: Implement API modules, `stickerCatalog.js`, `guestChatIdentity.js`, `useChatSocket.js`, and `useChatStore`**

Ensure `vue/src/api/chat.js` passes `{ headers: { 'X-Guest-Token': token }, skipUnauthorizedRedirect: true }` whenever operating in guest mode so unauthenticated homepage visitors never trigger login redirect toasts.

- [ ] **Step 4: Run test to verify pass**

Run: `npx vitest run src/features/chat/chatCore.test.js`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add vue/src/api/chat.js vue/src/api/feedback.js vue/src/features/chat vue/src/stores/chat.js
git commit -m "feat(web): 新增多角色聊天接口、内置驾考表情包目录、WebSocket 客户端与 Pinia 状态库"
```

---

### Task 10: WeChat-Style 3-Column Chat Components, Pinned Essence Bar & Platform Feedback UI

**Files:**
- Create: `vue/src/components/chat/ChatBusinessCard.vue`
- Create: `vue/src/components/chat/ChatEmojiStickerPopover.vue`
- Create: `vue/src/components/chat/ChatForwardDialog.vue`
- Create: `vue/src/components/chat/ChatConversationList.vue`
- Create: `vue/src/components/chat/ChatMessageStream.vue`
- Create: `vue/src/components/chat/ChatComposer.vue`
- Create: `vue/src/components/chat/ChatRightDrawer.vue`
- Create: `vue/src/components/chat/PlatformFeedbackView.vue`
- Create: `vue/src/components/chat/ChatWorkspace.vue`
- Create: `vue/src/views/chat/MessagesPage.vue`
- Test: `vue/src/components/chat/ChatWorkspace.test.js`

**Interfaces:**
- Consumes: Task 9 `useChatStore`, `stickerCatalog.js`, `vue/src/api/feedback.js`.
- Produces: Reusable `<ChatWorkspace :mode="'WORKSPACE' | 'GUEST'" />` and route view `MessagesPage.vue`.

- [ ] **Step 1: Write failing Vitest tests for WeChat interactions (quote reply banner + click jump highlight, pinned essence banner & coach toggle, `@mention` picker + `[有人@我]` badge, emoji & driving sticker send, dual-perspective suggestion pills fill/send, platform feedback service-notification cards & admin reply)**

```js
describe('ChatWorkspace & PlatformFeedbackView', () => {
  it('renders quote preview, submits replyToMsgId, and highlights quoted bubble on click', async () => {})
  it('displays pinned essence bar at top of group chat and lets coach toggle essence on own message only', async () => {})
  it('fills composer when clicking contextual suggestion pill and refreshes suggestions on quote', async () => {})
  it('renders WeChat-style service notification cards for student feedback and inbox actions for admin', async () => {})
})
```

- [ ] **Step 2: Run test to verify failure**

Run: `npx vitest run src/components/chat/ChatWorkspace.test.js`
Expected: FAIL.

- [ ] **Step 3: Implement all chat & platform feedback Vue components matching existing workspace cobalt-blue light/dark CSS tokens (`--ws-*`)**

Follow Spec §12.1 wireframe: left panel (search, filter tabs All/Unread/Groups, pinned Platform Service Notification / Admin Feedback Inbox, conversation rows with online dot, role badge, `[有人@我]`, unread count), center panel (header with online/typing status, collapsible group announcement & pinned essence bar, message stream with quote block, reactions bar, hover/context actions Quote/React/PinEssence/Forward/Recall, read receipt indicator, business cards, bottom composer with quote strip, AI suggestion pills, Emoji/Sticker popover, `@member` popup), right collapsible drawer (in-chat search + cards-only filter, group members + read details). All text rendered via safe Vue interpolation (zero `v-html`).

- [ ] **Step 4: Run test to verify pass**

Run: `npx vitest run src/components/chat/ChatWorkspace.test.js`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add vue/src/components/chat vue/src/views/chat/MessagesPage.vue
git commit -m "feat(web): 实现类微信三栏聊天工作台、群精华置顶与平台服务通知反馈视图"
```

---

### Task 11: Full-Site Integration (MainLayout, Homepage Guest Inquiry, WrongBook, Appointments & Login Claim)

**Files:**
- Modify: `vue/src/router/routes.js` (add `/app/messages` in `概览与智能` for `['ADMIN','SCHOOL','COACH','STUDENT']`)
- Modify: `vue/src/layout/MainLayout.vue` (add `MessageSquare` icon mapping, top-bar message badge button, start/stop `useChatStore` WS lifecycle)
- Modify: `vue/src/components/workspace/AlertCenterDrawer.vue` (render `PLATFORM_FEEDBACK` badge/filter and navigate to `/app/messages?tab=feedback&feedbackId=...`)
- Modify: `vue/src/utils/labelMaps.js` (add `PLATFORM_FEEDBACK` alert type label, feedback status/category/urgency Chinese labels)
- Create: `vue/src/components/chat/GuestInquiryWidget.vue` (floating homepage consultation widget reusing `ChatWorkspace mode="GUEST"`)
- Modify: `vue/src/components/home/SchoolDiscoverySection.vue` (add «咨询驾校» in school detail modal & «咨询报班» on coach ranking items emitting `inquire-school({ schoolId, coachId })`)
- Modify: `vue/src/views/HomePage.vue` (mount `GuestInquiryWidget`, handle `inquire-school` & `?enrollSchoolId=` prefill)
- Modify: `vue/src/views/mock/WrongBook.vue` (add «问问教练» button sending `CARD_WRONG_QUESTION` to bound coach conversation)
- Modify: `vue/src/views/teaching/AppointmentList.vue` (add «联系教练 / 联系学员» on bound or active `BOOKED`/`CHECKED_IN` rows sending `CARD_APPOINTMENT`)
- Modify: `vue/src/views/Login.vue` & `vue/src/views/Register.vue` (silent `claimGuestIfNeeded()` for `STUDENT` + honor `enrollSchoolId` query)
- Test: `vue/src/components/chat/ChatSiteIntegration.test.js`

**Interfaces:**
- Consumes: Task 9 `useChatStore`, Task 10 `ChatWorkspace.vue`, existing layout/home/wrong-book/appointment views.
- Produces: Complete end-to-end user entry points across Guest, Student, Coach, School, and Admin flows.

- [ ] **Step 1: Write failing integration tests for sidebar 4-group preservation, homepage coach->school inquiry attribution, WrongBook «问问教练», AppointmentList active-only contact button, and AlertCenterDrawer `PLATFORM_FEEDBACK` jump**

```js
describe('Chat full-site integration', () => {
  it('routes coach ranking inquiry to school window with coachId attribution card', async () => {})
  it('shows contact button on AppointmentList only for bound coach or active BOOKED/CHECKED_IN rows', async () => {})
  it('sends CARD_WRONG_QUESTION from WrongBook to coach chat', async () => {})
  it('renders PLATFORM_FEEDBACK alert in AlertCenterDrawer and navigates to feedback detail', async () => {})
})
```

- [ ] **Step 2: Run new integration test + existing `MainLayout.test.js` & `SchoolDiscoverySection.test.js` to verify red/baseline**

Run: `npx vitest run src/components/chat/ChatSiteIntegration.test.js`
Expected: FAIL.

- [ ] **Step 3: Implement all site-wide entry points cleanly without regressing existing tests**

Update `MainLayout.test.js` mock (if needed for `useChatStore` / `@/api/chat` / `@/api/feedback`) without weakening any existing assertion on the 4-group menu contract.

- [ ] **Step 4: Run integration tests + impacted existing specs**

Run: `npx vitest run src/components/chat/ChatSiteIntegration.test.js src/layout/MainLayout.test.js src/components/home/SchoolDiscoverySection.test.js src/components/workspace/AlertCenterAndRemind.test.js`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add vue/src
git commit -m "feat(web): 打通全站消息入口、首页游客咨询浮窗、错题约车卡片与登录认领闭环"
```

---

### Task 12: Real MySQL 8 Migration Drill, Full Regression Suite & Handoff Evidence

**Files:**
- Create: `docs/superpowers/evidence/2026-12-25-multi-role-im-and-feedback-verification.md`
- Modify: `AGENTS.md` (append milestone evidence & rollback anchor note)
- Modify: `CODEBUDDY.md` (append current state update)

- [ ] **Step 1: Run real MySQL 8 isolated temp DB Flyway forward (`V20260101`..`V20261225`) + rollback (`R20261225`) + re-apply zero-drift drill**

Verify exit code 0, all 7 new tables created with `utf8mb4_unicode_ci`, rollback cleanly drops all 7 tables leaving schema identical to `V20261223`, and re-apply succeeds cleanly; also sync local dev DB `jiakao_yidiantong` to `V20261225` if running locally.

- [ ] **Step 2: Run full backend Maven test suite & package build**

Run (in `springboot/`): `mvn test -s ../.tools/maven-settings.xml` and `mvn package -DskipTests -s ../.tools/maven-settings.xml`
Expected: 0 failures, 0 errors, `V20261225__multi_role_im_and_feedback.sql` packaged inside `target/classes/db/migration/`.

- [ ] **Step 3: Run full frontend Vitest suite & Vite production build**

Run (in `vue/`): `npm run test` and `npm run build`
Expected: all test files pass, production bundle builds with 0 errors.

- [ ] **Step 4: Write verification evidence doc & update `AGENTS.md` / `CODEBUDDY.md` and commit**

Record exact commands, exit codes, test counts, and AC-IM-01..AC-IM-08 evidence table in `docs/superpowers/evidence/2026-12-25-multi-role-im-and-feedback-verification.md`.

```bash
git add docs/superpowers/evidence/2026-12-25-multi-role-im-and-feedback-verification.md AGENTS.md CODEBUDDY.md
git commit -m "docs(chat): 落盘多角色实时通信与平台反馈验收证据并更新交接文档"
```

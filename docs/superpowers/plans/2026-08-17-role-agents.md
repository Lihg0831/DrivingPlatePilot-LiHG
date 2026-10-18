# Role-Specific AI Agents Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add coach, driving-school, and administrator AI Agents that perform user-initiated, scope-safe analysis, return recommendations, and persist every run without changing business data.

**Architecture:** Extend the existing in-process Agent and history infrastructure with a shared role-agent runtime, server-derived role profiles, strict scope resolution, deterministic read-only Tools, and structured results. The browser submits only analysis type, period, and focus; the backend derives all user, coach, and school identifiers from the authenticated `SecurityUser`, applies SQL-level scope predicates, and persists sanitized results through `AiAgentRunService`.

**Tech Stack:** Java 17, Spring Boot 3.2.5, Spring Security, MyBatis-Plus, MySQL 8, Jackson, JUnit 5, Mockito, AssertJ, Vue 3.4, Pinia, Vue Router, Element Plus, Vitest, Vue Test Utils, Playwright.

---

## Scope And File Map

This plan implements `docs/superpowers/specs/2026-08-17-role-agents-design.md`. It preserves the student `POST /api/ai/driving-agent/advice` workflow and introduces no scheduler, notification channel, approval flow, write Tool, new database table, or external service.

The v1 public contracts are `POST /api/ai/role-agent/analyses`, `GET /api/ai/agent-runs?agentType=<fixed-role-type>`, and `GET /api/ai/agent-runs/{id}`. Future business mutations are deliberately outside this plan; the reserved extension chain remains `ActionProposal -> explicit user confirmation -> business approval -> existing protected business service -> audit`, and no stage of that chain is implemented or callable in v1.

### Database

- Create `database/migrations/V20260817__role_agent_read_indexes.sql`: composite indexes for role-scoped reads.
- Create `database/migrations/R20260817__role_agent_read_indexes.sql`: remove only those indexes.

### Backend contracts and security

- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentType.java`: role-to-agent mapping.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentAnalysisType.java`: nine allowed analysis types and display metadata.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentAnalysisRequest.java`: only `analysisType`, `periodDays`, and `focus`.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentAnalysisResponse.java`: structured persisted response.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentPriority.java` and `RoleAgentRecommendation.java`: safe result items without object IDs or contact fields.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/security/RoleAgentRequestParser.java`: strict raw-JSON whitelist and type validation.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/security/RoleAgentSensitiveDataPolicy.java`: reject sensitive focus text and redact model output.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/scope/AgentScope.java`, `AgentScopeResolver.java`, and `ScopeUnavailableException.java`: server-derived coach, school, and platform scopes.
- Modify `springboot/src/main/java/com/jiakao/ydt/ai/AiRequestGuard.java` and `springboot/src/main/java/com/jiakao/ydt/config/AiRateLimitProperties.java`: role-agent size and rate limits.
- Modify `springboot/src/main/java/com/jiakao/ydt/config/AiAgentProperties.java`: role-agent global and per-role feature flags.

### Backend profiles, facts, and runtime

- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/profile/RoleAgentProfile.java` and `RoleAgentProfileRegistry.java`: fixed server-side role profiles and plans.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentTool.java`, `RoleAgentToolContext.java`, and `RoleAgentToolRegistry.java`: named read-only Tool contract.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactRows.java`: mapper projection POJOs containing only safe fields.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactBundle.java`: bounded safe fact data passed to assembly/model layers.
- Create `springboot/src/main/java/com/jiakao/ydt/mapper/RoleAgentFactMapper.java`: explicit scoped aggregate/person queries; no dynamic SQL and no `SELECT *`.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactReader.java`: nine task-specific reads and deterministic risk calculations.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/CoachRoleAgentTool.java`, `SchoolRoleAgentTool.java`, and `AdminRoleAgentTool.java`.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentResultAssembler.java`: `ANALYZED`, `NO_DATA`, and `PARTIAL` responses.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeService.java`: optional bounded model/RAG summary with deterministic fallback.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeVerifier.java`: reject model text that introduces names, numbers, statuses, or actions absent from deterministic facts.
- Create `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentRuntime.java`: lifecycle, deadline, Tool trace, degradation, and history persistence.
- Create `springboot/src/main/java/com/jiakao/ydt/controller/RoleAgentController.java`: `POST /ai/role-agent/analyses`.
- Modify `springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java`: accept trusted role-agent facts without implicitly loading a second role context.
- Modify `springboot/src/main/java/com/jiakao/ydt/ai/history/AiAgentRunService.java`: controlled failure-category overload while preserving existing behavior.
- Modify `springboot/src/main/resources/application.yml`: default-off role-agent flags.
- Modify `.env.example`: document the four role-agent feature flags and request limits without enabling them.

### Frontend

- Modify `vue/src/api/ai.js`: role-agent analysis API.
- Create `vue/src/features/role-agent/catalog.js`: role-specific presentation catalog and safe shortcut suggestions.
- Create `vue/src/components/ai/RoleAgentShortcut.vue`: query-only navigation without IDs.
- Create `vue/src/components/ai/RoleAgentResult.vue`: structured result renderer.
- Create `vue/src/components/ai/RoleAgentWorkspace.vue`: form, execution state, result, and existing history integration.
- Create `vue/src/views/ai/RoleAgentWorkspacePage.vue`: derive presentation profile from the current store role.
- Modify `vue/src/router/index.js` and `vue/src/layout/MainLayout.vue`: role-restricted “智能助手” route/navigation.
- Modify `vue/src/views/Dashboard.vue`, `vue/src/views/teaching/CoachStudents.vue`, `vue/src/views/enrollment/EnrollmentList.vue`, `vue/src/views/teaching/AppointmentList.vue`, `vue/src/views/teaching/TrainingList.vue`, and `vue/src/views/exam/ExamRegistration.vue`: safe shortcuts only.

---

### Task 1: Define Role-Agent Contracts And Feature Flags

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentType.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentAnalysisType.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentAnalysisRequest.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentAnalysisResponse.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentPriority.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentRecommendation.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/config/AiAgentProperties.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentContractTest.java`

- [ ] **Step 1: Write the failing contract test**

Assert the exact mappings below and Jackson serialization contains no `userId`, `studentId`, `coachId`, `schoolId`, phone, email, identity-card, credential, or action field.

```java
assertThat(RoleAgentType.forRole("COACH").agentType()).isEqualTo("COACH_TEACHING");
assertThat(RoleAgentType.forRole("SCHOOL").agentType()).isEqualTo("SCHOOL_OPERATION");
assertThat(RoleAgentType.forRole("ADMIN").agentType()).isEqualTo("ADMIN_GOVERNANCE");
assertThat(RoleAgentAnalysisType.forAgent(RoleAgentType.COACH_TEACHING))
        .containsExactly(STUDENT_RISK_REVIEW, TEACHING_PLAN, EXAM_READINESS);
assertThat(RoleAgentAnalysisType.forAgent(RoleAgentType.SCHOOL_OPERATION))
        .containsExactly(OPERATIONS_PULSE, COACH_LOAD_REVIEW, STUDENT_PROGRESS_RISK);
assertThat(RoleAgentAnalysisType.forAgent(RoleAgentType.ADMIN_GOVERNANCE))
        .containsExactly(PLATFORM_PULSE, DATA_QUALITY_REVIEW, AI_GOVERNANCE_REVIEW);
```

- [ ] **Step 2: Run the focused test and verify failure**

Run from `springboot`: `mvn.cmd -Dtest=RoleAgentContractTest test`

Expected: compilation fails because role-agent contracts do not exist.

- [ ] **Step 3: Implement immutable contracts**

Use these public shapes consistently in all later tasks:

```java
public record RoleAgentAnalysisRequest(String analysisType, Integer periodDays, String focus) {}

public record RoleAgentPriority(
        String displayName,
        String priority,
        List<String> evidence,
        LocalDateTime dataAsOf,
        String recommendation) {}

public record RoleAgentRecommendation(String priority, String text) {}

public record RoleAgentAnalysisResponse(
        Long runId,
        String agentType,
        String analysisType,
        String resultState,
        boolean degraded,
        String scopeLabel,
        LocalDateTime generatedAt,
        String summary,
        List<RoleAgentPriority> priorities,
        List<RoleAgentRecommendation> recommendations,
        List<String> dataCaveats,
        List<AiSource> sources,
        List<AiAgentToolTrace> steps) {}
```

`RoleAgentAnalysisType` owns `roleAgentType`, Chinese title, default period, Tool name, and a `usesKnowledge` flag. Only `EXAM_READINESS` uses public RAG evidence in v1; the other eight tasks use business facts and optional model summarization without RAG.

- [ ] **Step 4: Add default-off nested role-agent flags**

Add `RoleAgents roleAgents = new RoleAgents()` to `AiAgentProperties` with `enabled`, `coachEnabled`, `schoolEnabled`, and `adminEnabled`, all defaulting to `false`. Add `enabledFor(RoleAgentType)` so runtime code never interprets role strings itself. Keep existing `enabled`, `maxToolCalls`, `maxReplans`, and `maxExecutionMillis` semantics unchanged for the student Agent.

- [ ] **Step 5: Run test and compile**

Run: `mvn.cmd -Dtest=RoleAgentContractTest test`

Expected: PASS.

Run: `mvn.cmd -DskipTests compile`

Expected: BUILD SUCCESS.

- [ ] **Step 6: Commit the contract slice**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/role/model springboot/src/main/java/com/jiakao/ydt/config/AiAgentProperties.java springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentContractTest.java
git commit -m "feat: define role agent contracts"
```

### Task 2: Enforce Strict Request Shape, Limits, And Sensitive-Text Rejection

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/security/RoleAgentRequestParser.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/security/RoleAgentSensitiveDataPolicy.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/AiRequestGuard.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/config/AiRateLimitProperties.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentRequestParserTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/AiRequestGuardTest.java`

- [ ] **Step 1: Write failing parser and guard tests**

Cover null/non-object JSON, missing/blank type, period outside `1..365`, focus over 200 Unicode code points, unknown properties, canonicalized identity fields (`student_id`, `school-id`, `targetUserId`, ID lists), and focus containing phone, Chinese ID-card, JWT, `password=`, `apiKey=`, `sk-`, `jdbc:mysql`, or `Authorization: Bearer` patterns. Verify two different users have separate rate buckets.

```java
assertThatThrownBy(() -> parser.parse(objectNode.put("studentId", 9)))
        .hasMessageContaining("不允许指定人员或组织范围");
assertThatThrownBy(() -> parser.parse(objectNode.put("extra", true)))
        .hasMessageContaining("不支持的字段");
assertThatThrownBy(() -> guard.checkRoleAgent(coach, request("TEACHING_PLAN", 0, null)))
        .hasMessageContaining("1 到 365");
```

- [ ] **Step 2: Run tests and verify failure**

Run: `mvn.cmd -Dtest=RoleAgentRequestParserTest,AiRequestGuardTest test`

Expected: FAIL because parser and role-agent guard are absent.

- [ ] **Step 3: Implement strict raw-JSON parsing**

`RoleAgentRequestParser.parse(JsonNode)` must require an object, accept exactly `analysisType`, `periodDays`, and `focus`, reject every other property, normalize keys by removing `_` and `-` and lowercasing before identity checks, then construct `RoleAgentAnalysisRequest`. It must never accept a free-form map downstream.

- [ ] **Step 4: Implement sensitive-data policy**

Expose `rejectFocus(String)` and `redactModelText(String)`. Input detection rejects rather than stores sensitive content. Output redaction replaces detected literals with `[已隐藏]`; it never logs the matched value. Add an assertion that sanitized model output contains no original phone, ID-card, JWT, secret, or credential fragment.

- [ ] **Step 5: Extend request rate limiting**

Add `roleAgentRequestsPerWindow = 10` and `maxRoleAgentFocusChars = 200` to `AiRateLimitProperties`. Add `checkRoleAgent(SecurityUser, RoleAgentAnalysisRequest)` to `AiRequestGuard`, using operation key `role-agent`, code-point length, authentication enforcement, period validation, and the sensitive-data policy. Do not modify existing chat/student-Agent bucket keys.

- [ ] **Step 6: Run focused tests and commit**

Run: `mvn.cmd -Dtest=RoleAgentRequestParserTest,AiRequestGuardTest test`

Expected: PASS.

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/role/security springboot/src/main/java/com/jiakao/ydt/ai/AiRequestGuard.java springboot/src/main/java/com/jiakao/ydt/config/AiRateLimitProperties.java springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentRequestParserTest.java springboot/src/test/java/com/jiakao/ydt/ai/AiRequestGuardTest.java
git commit -m "feat: guard role agent requests"
```

### Task 3: Resolve Server-Owned Scope And Role Profiles

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/scope/AgentScope.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/scope/AgentScopeResolver.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/scope/ScopeUnavailableException.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/profile/RoleAgentProfile.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/profile/RoleAgentProfileRegistry.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/role/scope/AgentScopeResolverTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/role/profile/RoleAgentProfileRegistryTest.java`

- [ ] **Step 1: Write failing scope tests**

For a coach, capture the `SysCoachMapper.selectOne` wrapper and assert both verified user ID and JWT school ID are required; return `SCOPE_UNAVAILABLE` for missing school, missing coach, mismatched school, disabled/missing school, or disabled user. For a school account, require `SysSchool.id == SecurityUser.schoolId`, `SysSchool.userId == SecurityUser.id`, and active status. Admin scope contains no school or coach ID.

- [ ] **Step 2: Run tests and verify failure**

Run: `mvn.cmd -Dtest=AgentScopeResolverTest,RoleAgentProfileRegistryTest test`

Expected: FAIL because resolver/profile types do not exist.

- [ ] **Step 3: Implement the internal scope record**

```java
public record AgentScope(
        RoleAgentType agentType,
        Long schoolId,
        Long coachId,
        String scopeLabel) {
    public AgentScope {
        Objects.requireNonNull(agentType);
        Objects.requireNonNull(scopeLabel);
    }
}
```

Use fixed labels: coach `本人名下且同校的报名学员`, school `本驾校教练与报名学员`, admin `平台聚合数据（不含个人明细）`. IDs stay internal and never enter response/history/model serialization.

- [ ] **Step 4: Implement fail-closed resolution**

`AgentScopeResolver.resolve(SecurityUser, RoleAgentType)` must first prove the authenticated role matches the requested profile. It must query coach with `user_id`, compare coach school to the JWT school, and verify the school record. It must query a school record by JWT school and verify its owning user. No missing link may fall back to a broader scope.

- [ ] **Step 5: Implement profile registry**

Create exactly three immutable profiles. `requireProfile(SecurityUser)` derives the profile from `roleCode`; `requireAnalysis(profile, String)` accepts only the three types owned by that profile. Each analysis maps to one fixed fact Tool and optional knowledge step; no model-produced Tool name is accepted.

- [ ] **Step 6: Run tests and commit**

Run: `mvn.cmd -Dtest=AgentScopeResolverTest,RoleAgentProfileRegistryTest test`

Expected: PASS, including cross-school and cross-role denials.

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/role/scope springboot/src/main/java/com/jiakao/ydt/agent/role/profile springboot/src/test/java/com/jiakao/ydt/agent/role/scope springboot/src/test/java/com/jiakao/ydt/agent/role/profile
git commit -m "feat: resolve role agent scope"
```

### Task 4: Add Read-Path Indexes

**Files:**
- Create: `database/migrations/V20260817__role_agent_read_indexes.sql`
- Create: `database/migrations/R20260817__role_agent_read_indexes.sql`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/role/facts/RoleAgentIndexMigrationTest.java`

- [ ] **Step 1: Write the failing migration contract test**

Read both SQL files and assert forward/rollback symmetry for these exact index names:

```text
idx_ra_student_school_coach
idx_ra_appointment_school_coach_time
idx_ra_appointment_school_time_status
idx_ra_training_school_coach_date
idx_ra_training_school_student_date
idx_ra_exam_reg_school_student_date
idx_ra_exam_reg_school_date_status
idx_ra_enrollment_school_created_status
idx_ra_mock_exam_user_created
idx_ra_ai_run_type_status_completed
```

- [ ] **Step 2: Run and verify failure**

Run: `mvn.cmd -Dtest=RoleAgentIndexMigrationTest test`

Expected: FAIL because migration files do not exist.

- [ ] **Step 3: Create forward and rollback SQL**

The forward file uses `CREATE INDEX` on existing tables only. The rollback file uses `DROP INDEX <name> ON <table>` in reverse order. Do not alter columns or drop existing indexes.

- [ ] **Step 4: Run contract test and commit**

Run: `mvn.cmd -Dtest=RoleAgentIndexMigrationTest test`

Expected: PASS.

```powershell
git add database/migrations/V20260817__role_agent_read_indexes.sql database/migrations/R20260817__role_agent_read_indexes.sql springboot/src/test/java/com/jiakao/ydt/agent/role/facts/RoleAgentIndexMigrationTest.java
git commit -m "perf: index role agent reads"
```

### Task 5: Implement Scope-Bound Fact Queries And Read-Only Tools

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactRows.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactBundle.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/mapper/RoleAgentFactMapper.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactReader.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentToolContext.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentToolRegistry.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/CoachRoleAgentTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/SchoolRoleAgentTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/AdminRoleAgentTool.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactMapperSecurityContractTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactReaderTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/role/tool/RoleAgentToolRegistryTest.java`

- [ ] **Step 1: Write failing SQL security-contract tests**

Reflect over every `@Select` in `RoleAgentFactMapper`. Assert no query contains `SELECT *`, `phone`, `email`, `id_card`, `password`, `token`, `remark`, or credential columns. Assert coach-person queries contain both `s.school_id = #{schoolId}` and `s.coach_id = #{coachId}`; school-person queries contain `s.school_id = #{schoolId}`; every joined appointment/training/registration alias repeats the same school predicate. Assert admin methods return only count/status/date-bucket/school-aggregate projections.

- [ ] **Step 2: Write failing reader and Tool tests**

Cover all nine analysis types. Inject rows from another coach/school into mocked mapper responses and assert the reader rejects inconsistent returned scope markers instead of passing them onward. Verify candidate lists are capped at 50, evidence lists at 5, text at 200 code points, and fact bundles contain no IDs or contact fields. Verify registry rejects unknown, duplicate, mismatched-role, and names containing `CREATE`, `UPDATE`, `DELETE`, `APPROVE`, `NOTIFY`, or `SEND`.

- [ ] **Step 3: Run tests and verify failure**

Run: `mvn.cmd -Dtest=RoleAgentFactMapperSecurityContractTest,RoleAgentFactReaderTest,RoleAgentToolRegistryTest test`

Expected: FAIL because mapper, reader, and Tool registry are absent.

- [ ] **Step 4: Implement explicit mapper projections**

Use annotated, parameterized SQL. The coach person-query pattern must be structurally equivalent to:

```java
@Select("""
    SELECT COALESCE(NULLIF(u.nickname, ''), u.username) AS displayName,
           s.learning_stage AS learningStage,
           MAX(a.appointment_time) AS lastAppointmentAt,
           MAX(t.training_date) AS lastTrainingDate,
           AVG(t.score) AS averageTrainingScore,
           AVG(m.score) AS averageMockScore,
           MAX(er.exam_date) AS lastExamDate
    FROM sys_student s
    JOIN sys_user u ON u.id = s.user_id AND u.status = 1
    LEFT JOIN (
        SELECT student_id, MAX(appointment_time) AS appointment_time
        FROM biz_appointment
        WHERE school_id = #{schoolId} AND coach_id = #{coachId}
          AND appointment_time >= #{fromDateTime}
        GROUP BY student_id
    ) a ON a.student_id = s.id
    LEFT JOIN (
        SELECT student_id, MAX(training_date) AS training_date, AVG(score) AS score
        FROM biz_training
        WHERE school_id = #{schoolId} AND coach_id = #{coachId}
          AND training_date >= #{fromDate}
        GROUP BY student_id
    ) t ON t.student_id = s.id
    LEFT JOIN (
        SELECT user_id, AVG(score) AS score
        FROM biz_mock_exam
        WHERE create_time >= #{fromDateTime}
        GROUP BY user_id
    ) m ON m.user_id = s.user_id
    LEFT JOIN (
        SELECT student_id, MAX(exam_date) AS exam_date
        FROM biz_exam_registration
        WHERE school_id = #{schoolId} AND create_time >= #{fromDateTime}
        GROUP BY student_id
    ) er ON er.student_id = s.id
    WHERE s.school_id = #{schoolId} AND s.coach_id = #{coachId}
    GROUP BY s.id, u.nickname, u.username, s.learning_stage
    ORDER BY s.id
    LIMIT #{limit}
    """)
List<PersonFactRow> selectCoachStudentFacts(...);
```

Do not derive a latest status with `MAX(status)`: use a separate latest-row query ordered by `create_time DESC, id DESC`, or a deterministic ordered aggregate, while repeating the same school/coach predicate. Add separate queries for school status distributions, coach load, school student progress, platform counts/trends, data-quality categories, and AI-run governance counts. Enrollment queries select only status/count/date bucket; they never select applicant name, phone, ID-card, or remark.

- [ ] **Step 5: Implement deterministic fact assembly**

`RoleAgentFactReader.read(type, scope, periodDays)` dispatches nine explicit methods. It calculates risk from facts, not from model output: inactivity, missing coach, low recent score, stalled registration, overload, status backlog, missing bindings, and AI/RAG failure rates. It emits only safe `Metric`, `Candidate`, and `Caveat` nested records in `RoleAgentFactBundle`.

For `AI_GOVERNANCE_REVIEW`, `AdminRoleAgentTool` also reads `RagIndexService.status()` and copies only enabled/running/status/count/timestamp fields. It excludes collection names, provider failure messages, connection details, and `firstFailure` from facts, model context, response, and history.

- [ ] **Step 6: Implement strict Tool registry**

```java
public interface RoleAgentTool {
    String name();
    RoleAgentType owner();
    RoleAgentFactBundle execute(RoleAgentToolContext context);
}

public record RoleAgentToolContext(
        SecurityUser user,
        AgentScope scope,
        RoleAgentAnalysisType analysisType,
        int periodDays,
        LocalDateTime generatedAt) {}
```

Register only `COACH_FACTS`, `SCHOOL_FACTS`, and `ADMIN_FACTS`. Registry execution verifies Tool owner equals scope/profile owner. There is no arbitrary input map and no write-capable service dependency.

- [ ] **Step 7: Run tests and commit**

Run: `mvn.cmd -Dtest=RoleAgentFactMapperSecurityContractTest,RoleAgentFactReaderTest,RoleAgentToolRegistryTest test`

Expected: PASS.

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/role/facts springboot/src/main/java/com/jiakao/ydt/agent/role/tool springboot/src/main/java/com/jiakao/ydt/mapper/RoleAgentFactMapper.java springboot/src/test/java/com/jiakao/ydt/agent/role/facts springboot/src/test/java/com/jiakao/ydt/agent/role/tool
git commit -m "feat: add scoped role agent facts"
```

### Task 6: Assemble Results, Bound Model Use, And Persist Run Lifecycles

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentResultAssembler.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeVerifier.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentRuntime.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiAgentRunService.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentResultAssemblerTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeServiceTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentRuntimeTest.java`
- Modify test: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiAgentRunServiceTest.java`

- [ ] **Step 1: Write failing state and lifecycle tests**

Verify: facts produce `ANALYZED/SUCCEEDED`; no rows produce `NO_DATA/SUCCEEDED`; optional RAG/model failure produces `PARTIAL/DEGRADED`; scope failure persists `FAILED` with category `SCOPE_UNAVAILABLE`; required fact Tool failure persists `FAILED`; timeout stops later steps; every successful response includes the persisted run ID. Verify request/history JSON contains only the three request fields and safe result DTO fields.

- [ ] **Step 2: Write failing narrative safety tests**

Mock model output containing a phone, JWT, new name, new number, invented status, and an execution verb. Assert the verifier discards that entire model summary, returns the deterministic summary plus a caveat, and leaves deterministic priority/evidence arrays unchanged. Separately verify sensitive literals are redacted before any accepted text is returned or stored. Verify the model receives the bounded safe fact bundle and never receives internal IDs.

- [ ] **Step 3: Run tests and verify failure**

Run: `mvn.cmd -Dtest=RoleAgentResultAssemblerTest,RoleAgentNarrativeServiceTest,RoleAgentRuntimeTest,AiAgentRunServiceTest test`

Expected: FAIL because services and controlled history failure overload are absent.

- [ ] **Step 4: Implement deterministic result assembly**

The assembler owns all priority levels, evidence, and recommendations. The model may replace only the bounded `summary` text. Build `NO_DATA` without calling model/RAG. Build `PARTIAL` when optional enrichment fails while facts remain usable. Cap priorities at 50, recommendations at 10, caveats at 10, and all strings before persistence.

- [ ] **Step 5: Add trusted-agent context to chat service**

Add this overload without changing existing `chat` or `chatWithRagContext` behavior:

```java
public AiChatResponse chatWithTrustedAgentContext(
        SecurityUser user,
        AiChatRequest request,
        String trustedAgentFacts,
        RagContextAssembler.RagContext ragContext)
```

Its system message labels the payload as immutable data, prohibits new facts/actions, and skips `AiRoleContextService.resolve` because the role-agent facts are already scope-resolved. Preserve role policy, prompt budget, provider error handling, and citations.

- [ ] **Step 6: Implement bounded narrative enrichment**

Call RAG only for `EXAM_READINESS`; use fixed public knowledge query text and the existing bounded assembler. Prompt the model for one Chinese summary under 180 code points, explicitly prohibiting names/numbers not present in facts and prohibiting commands or business actions. Before acceptance, `RoleAgentNarrativeVerifier` requires every name, numeric token, status token, and task-specific factual phrase in the model reply to be present in the deterministic draft/fact allowlist; it also rejects submit/approve/schedule/assign/notify/send/change-status verbs. Redact the accepted text. On verification, provider, or RAG failure, return deterministic summary and mark degradation.

- [ ] **Step 7: Add controlled history failures**

Overload `AiAgentRunService.fail` with `(SecurityUser, long runId, String errorType, String safeMessage, List<AiAgentToolTrace>)`. Normalize and bound type/message exactly like the existing exception overload. The existing overload delegates to it using exception class/message, preserving student behavior.

- [ ] **Step 8: Implement runtime order**

Use this exact lifecycle:

```text
resolve profile and allowed task
check feature flags
start RUNNING history row with sanitized request
resolve scope
execute the profile's one fact Tool within deadline
assemble deterministic result
optionally enrich summary/RAG
sanitize full response
complete history as SUCCEEDED or DEGRADED
```

On scope/fact/deadline failure, persist the controlled failure category and rethrow a safe `BusinessException`. Never include mapper rows, model response bodies, focus secrets, IDs, or stack traces in Tool trace/history.

- [ ] **Step 9: Run tests and commit**

Run: `mvn.cmd -Dtest=RoleAgentResultAssemblerTest,RoleAgentNarrativeServiceTest,RoleAgentRuntimeTest,AiAgentRunServiceTest test`

Expected: PASS.

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/role/service springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java springboot/src/main/java/com/jiakao/ydt/ai/history/AiAgentRunService.java springboot/src/test/java/com/jiakao/ydt/agent/role/service springboot/src/test/java/com/jiakao/ydt/ai/history/AiAgentRunServiceTest.java
git commit -m "feat: run and persist role agent analyses"
```

### Task 7: Expose The Role-Agent Endpoint And Configuration

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/controller/RoleAgentController.java`
- Modify: `springboot/src/main/resources/application.yml`
- Modify: `.env.example`
- Test: `springboot/src/test/java/com/jiakao/ydt/controller/RoleAgentControllerTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentConfigurationTest.java`

- [ ] **Step 1: Write failing controller tests**

Authenticate coach, school, and admin users and verify the controller passes the exact `SecurityUser` to parser/guard/runtime. Verify `@PreAuthorize("hasAnyRole('COACH','SCHOOL','ADMIN')")`. Verify student requests are forbidden. Verify an injected `schoolId` is rejected before runtime invocation.

- [ ] **Step 2: Run and verify failure**

Run: `mvn.cmd -Dtest=RoleAgentControllerTest,RoleAgentConfigurationTest test`

Expected: FAIL because endpoint/config properties are absent.

- [ ] **Step 3: Implement the endpoint**

```java
@PostMapping("/analyses")
@PreAuthorize("hasAnyRole('COACH','SCHOOL','ADMIN')")
public R<RoleAgentAnalysisResponse> analyze(@RequestBody(required = false) JsonNode payload) {
    SecurityUser user = SecurityUtils.requireUser();
    RoleAgentAnalysisRequest request = parser.parse(payload);
    requestGuard.checkRoleAgent(user, request);
    return R.ok(runtime.analyze(user, request));
}
```

Controller base path is `/ai/role-agent`; the deployed API is `/api/ai/role-agent/analyses` through the existing `/api` context/proxy.

- [ ] **Step 4: Add default-off configuration**

Under existing `ai.agent`, add:

```yaml
role-agents:
  enabled: ${AI_ROLE_AGENTS_ENABLED:false}
  coach-enabled: ${AI_ROLE_AGENT_COACH_ENABLED:false}
  school-enabled: ${AI_ROLE_AGENT_SCHOOL_ENABLED:false}
  admin-enabled: ${AI_ROLE_AGENT_ADMIN_ENABLED:false}
```

Under `ai.rate-limit`, add `role-agent-requests-per-window` and `max-role-agent-focus-chars`. Do not change existing student Agent defaults.

Add the same variable names to `.env.example` with `false` role flags and numeric limits. Do not add real credentials or environment-specific endpoints.

- [ ] **Step 5: Run controller/config tests and commit**

Run: `mvn.cmd -Dtest=RoleAgentControllerTest,RoleAgentConfigurationTest test`

Expected: PASS.

```powershell
git add springboot/src/main/java/com/jiakao/ydt/controller/RoleAgentController.java springboot/src/main/resources/application.yml .env.example springboot/src/test/java/com/jiakao/ydt/controller/RoleAgentControllerTest.java springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentConfigurationTest.java
git commit -m "feat: expose role agent analysis api"
```

### Task 8: Add Frontend API, Catalog, Route, And Navigation

**Files:**
- Modify: `vue/src/api/ai.js`
- Create: `vue/src/features/role-agent/catalog.js`
- Create: `vue/src/views/ai/RoleAgentWorkspacePage.vue`
- Modify: `vue/src/router/index.js`
- Modify: `vue/src/layout/MainLayout.vue`
- Modify test: `vue/src/layout/MainLayout.test.js`
- Create test: `vue/src/features/role-agent/catalog.test.js`
- Create test: `vue/src/router/roleAgentRoute.test.js`

- [ ] **Step 1: Write failing catalog, route, and navigation tests**

Assert the nine task mappings/defaults, `COACH_TEACHING`/`SCHOOL_OPERATION`/`ADMIN_GOVERNANCE` history types, and safe fallback to the role default. Assert `/app/intelligent-assistant` allows only `COACH`, `SCHOOL`, `ADMIN`. Assert “智能助手” appears for those roles and never for `STUDENT`.

- [ ] **Step 2: Run and verify failure**

Run from `vue`: `npm.cmd test -- catalog.test.js roleAgentRoute.test.js MainLayout.test.js`

Expected: FAIL because catalog/route/navigation are absent.

- [ ] **Step 3: Add the API and presentation catalog**

```js
export function runRoleAgentAnalysis(payload) {
  return request.post('/ai/role-agent/analyses', payload, { timeout: 45000 })
}
```

Catalog entries contain only labels, allowed analysis types, default period, scope label, and fixed agent type. `resolveWorkspace(roleCode)` returns null for students/unknown roles. `applySuggestion(roleCode, query)` accepts only an analysis type present in that role catalog, period in `[7,14,30,90,365]`, and bounded focus; it ignores every ID-like query field.

- [ ] **Step 4: Add route and navigation**

Add route name `RoleAgentWorkspace`, path `intelligent-assistant`, title `智能助手`, roles `['ADMIN','SCHOOL','COACH']`. Add the same role set to the workspace menu. Do not change existing role default paths.

- [ ] **Step 5: Add the page shell**

`RoleAgentWorkspacePage.vue` reads `store.user?.roleCode`, resolves the presentation catalog, and renders `RoleAgentWorkspace`. It does not accept an agent type or scope from the URL. On identity/role change it changes the component key to `${user.id}:${roleCode}` so in-memory result state is discarded.

Add a test that simulates login, logout, and role switching: the current result/error/form suggestion is cleared, the history component reloads with the new fixed agent type, and a late response from the previous identity is ignored.

- [ ] **Step 6: Run tests and commit**

Run: `npm.cmd test -- catalog.test.js roleAgentRoute.test.js MainLayout.test.js`

Expected: PASS.

```powershell
git add vue/src/api/ai.js vue/src/features/role-agent vue/src/views/ai/RoleAgentWorkspacePage.vue vue/src/router/index.js vue/src/layout/MainLayout.vue vue/src/layout/MainLayout.test.js vue/src/router/roleAgentRoute.test.js
git commit -m "feat: add role agent workspace route"
```

### Task 9: Build The Workspace, Structured Result, And History Recovery

**Files:**
- Create: `vue/src/components/ai/RoleAgentResult.vue`
- Create: `vue/src/components/ai/RoleAgentWorkspace.vue`
- Test: `vue/src/components/ai/RoleAgentResult.test.js`
- Test: `vue/src/components/ai/RoleAgentWorkspace.test.js`
- Reuse unchanged: `vue/src/components/ai/AgentRunHistory.vue`

- [ ] **Step 1: Write failing form and payload tests**

Mount each role profile. Submit and assert the API payload has exactly `analysisType`, `periodDays`, and optional `focus`; no `agentType`, user, student, coach, school, route object, or ID list. Assert submit is disabled while pending and duplicate clicks issue one request.

- [ ] **Step 2: Write failing result/history tests**

Cover `ANALYZED`, `NO_DATA`, `PARTIAL`, API failure, and history selection. Assert selecting history restores the structured result, retry reruns the current form, and identity key changes clear current result/error. Assert no action button contains submit, approve, schedule, notify, assign, change-status, or send behavior.

- [ ] **Step 3: Run and verify failure**

Run: `npm.cmd test -- RoleAgentResult.test.js RoleAgentWorkspace.test.js`

Expected: FAIL because components do not exist.

- [ ] **Step 4: Implement workspace state**

Render a compact segmented task selector, period select with `7/14/30/90/365`, optional 200-character focus input, primary “开始分析” button with `MagicStick`, and role scope tag. Pass the catalog’s fixed `agentType` only to `AgentRunHistory`; it is never part of the POST payload.

- [ ] **Step 5: Implement structured results**

Display in order: scope and generated time, summary, priorities, recommendations, caveats/degradation, sources when present, and collapsed Tool trace. Use stable responsive grid/table dimensions, wrap long text, cap the visible priority area with scrolling, and avoid nesting cards. `NO_DATA` uses an empty state and does not display invented recommendations.

- [ ] **Step 6: Integrate existing history**

Use:

```vue
<AgentRunHistory
  :agent-type="profile.agentType"
  :refresh-key="historyRefreshKey"
  @select="restoreHistoryResult"
  @retry="analyze"
/>
```

Increment refresh key only after a successful response. Keep history loading/error independent of the current analysis request.

- [ ] **Step 7: Run tests, build, and commit**

Run: `npm.cmd test -- RoleAgentResult.test.js RoleAgentWorkspace.test.js AgentRunHistory.test.js`

Expected: PASS.

Run: `npm.cmd run build`

Expected: Vite build completes with no unresolved imports.

```powershell
git add vue/src/components/ai/RoleAgentResult.vue vue/src/components/ai/RoleAgentWorkspace.vue vue/src/components/ai/RoleAgentResult.test.js vue/src/components/ai/RoleAgentWorkspace.test.js
git commit -m "feat: build role agent workspace"
```

### Task 10: Add Safe Contextual Shortcuts

**Files:**
- Create: `vue/src/components/ai/RoleAgentShortcut.vue`
- Create test: `vue/src/components/ai/RoleAgentShortcut.test.js`
- Modify: `vue/src/views/Dashboard.vue`
- Modify: `vue/src/views/teaching/CoachStudents.vue`
- Modify: `vue/src/views/enrollment/EnrollmentList.vue`
- Modify: `vue/src/views/teaching/AppointmentList.vue`
- Modify: `vue/src/views/teaching/TrainingList.vue`
- Modify: `vue/src/views/exam/ExamRegistration.vue`

- [ ] **Step 1: Write failing shortcut tests**

For every role/page mapping, assert `router.push` targets `RoleAgentWorkspace` and query contains only `analysisType`, `periodDays`, and optional `focus`. Feed a source row containing student/coach/school IDs and assert none appear in the route. Assert student pages render no shortcut.

- [ ] **Step 2: Run and verify failure**

Run: `npm.cmd test -- RoleAgentShortcut.test.js`

Expected: FAIL because shortcut component is absent.

- [ ] **Step 3: Implement the reusable shortcut**

The component accepts only an already-sanitized suggestion object from `catalog.js`, uses the Element Plus `MagicStick` icon, shows label `智能分析`, and navigates without accessing page rows, table selections, or current filter IDs.

- [ ] **Step 4: Add exact page suggestions**

```text
Dashboard: SCHOOL -> OPERATIONS_PULSE/30; ADMIN -> PLATFORM_PULSE/30
CoachStudents: COACH -> STUDENT_RISK_REVIEW/30
EnrollmentList: SCHOOL -> OPERATIONS_PULSE/30; ADMIN -> PLATFORM_PULSE/30
AppointmentList: COACH -> TEACHING_PLAN/14; SCHOOL -> OPERATIONS_PULSE/30; ADMIN -> PLATFORM_PULSE/30
TrainingList: COACH -> TEACHING_PLAN/14; SCHOOL -> COACH_LOAD_REVIEW/30; ADMIN -> PLATFORM_PULSE/30
ExamRegistration: COACH -> EXAM_READINESS/30; SCHOOL -> STUDENT_PROGRESS_RISK/30; ADMIN -> DATA_QUALITY_REVIEW/30
```

Place shortcuts in existing page headers/action toolbars. They prefill a general focus sentence only; they never include the currently viewed object or filters.

- [ ] **Step 5: Run tests/build and commit**

Run: `npm.cmd test -- RoleAgentShortcut.test.js RoleAgentWorkspace.test.js MainLayout.test.js`

Expected: PASS.

Run: `npm.cmd run build`

Expected: PASS.

```powershell
git add vue/src/components/ai/RoleAgentShortcut.vue vue/src/components/ai/RoleAgentShortcut.test.js vue/src/views/Dashboard.vue vue/src/views/teaching/CoachStudents.vue vue/src/views/enrollment/EnrollmentList.vue vue/src/views/teaching/AppointmentList.vue vue/src/views/teaching/TrainingList.vue vue/src/views/exam/ExamRegistration.vue
git commit -m "feat: add role agent shortcuts"
```

### Task 11: Run Cross-Role Security And Regression Verification

**Files:**
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentSecurityAcceptanceTest.java`
- Modify as needed only for test fixtures: existing role-agent tests from Tasks 1-7.
- Create: `docs/superpowers/reports/2026-08-17-role-agents-acceptance.md`

- [ ] **Step 1: Add cross-role acceptance fixtures**

Create two schools, two coaches in one school, one coach in the second school, and students split across those coaches/schools. Verify coach A receives only coach A + same-school students; school A receives only school A coaches/students; admin responses contain aggregate categories and no person names. Verify cross-user, cross-role, and cross-agent-type history detail/list access remains denied.

- [ ] **Step 2: Add no-write assertions**

Capture all injected dependencies reachable from `RoleAgentRuntime` and assert none are controller write services or business mappers used through insert/update/delete. Reflect over `RoleAgentTool` implementations and assert their constructor dependencies are limited to `RoleAgentFactReader`/read status services. Assert request properties named action, approve, schedule, notification, status change, or ID are rejected.

- [ ] **Step 3: Run focused backend suite**

Run from `springboot`:

```powershell
mvn.cmd -Dtest=RoleAgent*,AgentScopeResolverTest,AiAgentRunServiceTest,DrivingAgentWorkflowTest,DrivingAgentControllerTest,AiRequestGuardTest,AiRoleContextServiceTest test
```

Expected: all tests pass; existing student Agent tests remain unchanged.

- [ ] **Step 4: Run complete backend and frontend suites**

Run from `springboot`: `mvn.cmd test`

Expected: BUILD SUCCESS with zero failures/errors.

Run from `vue`: `npm.cmd test`

Expected: all Vitest suites pass.

Run from `vue`: `npm.cmd run build`

Expected: production build succeeds.

- [ ] **Step 5: Perform browser acceptance**

Start Spring Boot and Vite with role-agent flags enabled for local acceptance. Use the Playwright skill/wrapper at desktop `1440x900` and mobile `390x844` for coach, school, and admin. Verify the workspace is nonblank, no overlap/overflow occurs, console has no errors, each role sees its own task catalog/history type, shortcuts contain no IDs, loading disables resubmission, and historical results restore after refresh. Use seeded accounts to confirm coach/school scope and admin no-person-detail behavior.

- [ ] **Step 6: Record evidence**

Write the exact commands, pass counts, screenshots, test accounts used without credentials, scope observations, and remaining operational risks to `docs/superpowers/reports/2026-08-17-role-agents-acceptance.md`. Do not record tokens, passwords, phone numbers, ID cards, API keys, or database URLs.

- [ ] **Step 7: Commit verification artifacts**

```powershell
git add springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentSecurityAcceptanceTest.java docs/superpowers/reports/2026-08-17-role-agents-acceptance.md
git commit -m "test: verify role agent boundaries"
```

## Completion Criteria

- Coach, school, and admin workspaces launch together behind independent default-off server flags.
- Every request is user-initiated and every completed/degraded/failed execution is persisted to the existing Agent run history.
- Coach queries bind both coach ID and school ID derived from JWT/profile; school queries bind the current school; admin Tools expose aggregates only.
- No role-agent request, fact DTO, model prompt, response, history row, Tool trace, or log contains contact details, identity cards, credentials, tokens, or database connection data.
- No v1 code path can submit, approve, schedule, assign, notify, send, or update business data.
- Existing student Agent, chat, RAG management, reports, and business workflows pass regression tests.
- Backend tests, frontend tests, frontend build, and desktop/mobile browser acceptance all pass.

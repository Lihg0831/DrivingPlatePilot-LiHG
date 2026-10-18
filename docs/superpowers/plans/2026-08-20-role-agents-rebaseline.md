# Role-Agent Remaining Delivery Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (- [ ]) syntax for tracking.

**Goal:** Complete the approved coach, driving-school, and administrator read-only AI Agent feature without weakening data scope, history isolation, or the existing student Agent.

**Architecture:** Retain the committed public role-Agent contracts and reuse AiAgentRunService for user/role/agent-type isolated history. Build a server-owned request boundary, fail-closed scope/profile layer, scoped fact readers and whitelisted Tools, then a deterministic runtime that may enrich facts with bounded AI/RAG prose. The Vue workspace submits only analysis type, period, and focus; all organization scope comes from SecurityUser.

**Tech Stack:** Java 17, Spring Boot 3.2.5, Spring Security, MyBatis-Plus, MySQL 8, Jackson, JUnit 5, Mockito, AssertJ, Vue 3.4, Pinia, Vue Router, Element Plus, Vitest, Vue Test Utils, Playwright.

---

## Rebaseline

This plan supersedes the execution order in docs/superpowers/plans/2026-08-17-role-agents.md, while retaining the approved design in docs/superpowers/specs/2026-08-17-role-agents-design.md.

| Area | State on 2026-08-20 | Consequence |
| --- | --- | --- |
| Contracts | Complete | RoleAgentType, nine analysis types, public DTOs, and Java role flags were committed in 53b116b, 8d6393c, and d2e8a4c. Do not change public fields. |
| History | Reusable | AiAgentRunService isolates rows by user_id + role_code + agent_type. Do not create another history store. |
| Request boundary | Test-first only | Parser and guard tests exist, but the security package and checkRoleAgent are missing. Backend test compilation is red. |
| Scope/facts/runtime/API | Not implemented | No role-specific scope, profile, fact, Tool, runtime, or controller production class exists. |
| Vue workspace | Not implemented | AgentRunHistory, route meta roles, and menu filtering are reusable; catalog, POST helper, route, workspace, results, shortcuts, and tests do not exist. |

The first merge gate is deliberately narrow: finish the existing request-security tests and restore backend test compilation. Never delete, disable, or relocate those tests to make the build green.

## Ownership And Dependencies

| Lane | Owner | Exclusive paths | Start gate | Handoff |
| --- | --- | --- | --- | --- |
| B1 | Backend security | agent/role/security, scope, profile, AiRequestGuard, AiRateLimitProperties | Immediate | Green parser/scope tests, AgentScope, profile registry |
| B2 | Backend data | role Agent migrations, facts, Tools, RoleAgentFactMapper | Migrations immediate; facts after B1 | Bounded fact bundle and three fixed Tool names |
| B3 | Backend runtime | role service, RoleAgentController, OpenAiChatService/AiAgentRunService changes | B1+B2 green | Persisted, controlled POST analysis endpoint |
| F1 | Frontend foundation | api/ai.js, catalog, router, MainLayout | Immediate against frozen DTO fixtures | Fixed catalog, protected route, safe query parser |
| F2 | Frontend experience | workspace/result/shortcut components and six host pages | F1 catalog complete | Form, history restore, structured results, shortcuts |
| Q1 | QA/security | acceptance tests/report | Fixtures early; final after B3+F2 | Cross-role, regression, browser evidence |
| TL | Technical lead | No feature paths | Whole delivery | Interface review, merge gates, release decision |

~~~text
Wave 0: B1 request boundary
Wave 1: B1 scope/profile + B2 migration + F1 route/catalog
Wave 2: B2 facts/Tools + F2 workspace shell
Wave 3: B3 runtime/API + F2 result/shortcuts
Wave 4: Q1 full acceptance
~~~

No two lanes edit the same production file. F1 alone owns api/ai.js, router/index.js, and MainLayout.vue. B3 alone owns OpenAiChatService and AiAgentRunService. Handoffs must be committed contracts, not shared uncommitted edits.

## File Map

- Retain: springboot/src/main/java/com/jiakao/ydt/agent/role/model/*, config/AiAgentProperties.java, ai/history/AiAgentRunService.java.
- Create: agent/role/security/*, scope/*, profile/*, facts/*, tool/*, service/*, mapper/RoleAgentFactMapper.java, controller/RoleAgentController.java.
- Modify: AiRequestGuard.java, AiRateLimitProperties.java, OpenAiChatService.java, AiAgentRunService.java, application.yml, and .env.example.
- Create: database/migrations/V20260817__role_agent_read_indexes.sql and R20260817__role_agent_read_indexes.sql.
- Create/modify: vue/src/features/role-agent/*, views/ai/RoleAgentWorkspacePage.vue, components/ai/RoleAgentWorkspace.vue, RoleAgentResult.vue, RoleAgentShortcut.vue, api/ai.js, router/index.js, layout/MainLayout.vue, six shortcut host pages, and focused tests.
- Create: docs/superpowers/reports/2026-08-20-role-agents-acceptance.md.

### Task 1: Finish Request Security And Restore Backend Test Compilation

**Owner:** B1: Backend security

**Files:**

- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/security/RoleAgentRequestParser.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/security/RoleAgentSensitiveDataPolicy.java
- Modify: springboot/src/main/java/com/jiakao/ydt/ai/AiRequestGuard.java
- Modify: springboot/src/main/java/com/jiakao/ydt/config/AiRateLimitProperties.java
- Test: springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentRequestParserTest.java
- Test: springboot/src/test/java/com/jiakao/ydt/ai/AiRequestGuardTest.java

- [ ] **Step 1: Reproduce the current red test baseline without changing tests.**

~~~powershell
cd springboot
mvn.cmd "-Dtest=RoleAgentContractTest,RoleAgentRequestParserTest,AiRequestGuardTest" test
~~~

Expected: test compilation fails because agent.role.security and checkRoleAgent are absent.

- [ ] **Step 2: Implement strict raw-JSON parsing.**

RoleAgentRequestParser.parse(JsonNode) accepts only analysisType, periodDays, and focus. It rejects null/scalar/array JSON, missing/blank analysis type, non-integer period, all unknown properties, and canonicalized user/student/coach/school/ID-list override names.

~~~java
private static final Set<String> ALLOWED = Set.of("analysisType", "periodDays", "focus");
private static final Set<String> IDENTITY = Set.of(
        "userid", "targetuserid", "studentid", "studentids",
        "coachid", "coachids", "schoolid", "schoolids", "ids");

public RoleAgentAnalysisRequest parse(JsonNode payload) {
    if (payload == null || !payload.isObject()) {
        throw new BusinessException("角色 Agent 请求必须是对象");
    }
    payload.fieldNames().forEachRemaining(this::validateName);
    return new RoleAgentAnalysisRequest(
            requiredText(payload, "analysisType"),
            requiredInt(payload, "periodDays"),
            optionalText(payload, "focus"));
}

private void validateName(String name) {
    String normalized = name.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
    if (IDENTITY.contains(normalized)) {
        throw new BusinessException("不允许指定人员或组织范围");
    }
    if (!ALLOWED.contains(name)) {
        throw new BusinessException("不支持的字段: " + name);
    }
}
~~~

- [ ] **Step 3: Implement sensitive-focus rejection and redaction.**

Match mainland mobile numbers, Chinese ID cards, JWT-like tokens, password=, apiKey=, sk-, JDBC URLs, and Authorization: Bearer. The exception and logs must not include a match.

~~~java
public static void rejectFocus(String focus) {
    if (focus != null && SENSITIVE_PATTERN.matcher(focus).find()) {
        throw new BusinessException("关注点不能包含敏感信息");
    }
}

public static String redactModelText(String text) {
    return text == null ? "" : SENSITIVE_PATTERN.matcher(text).replaceAll("[已隐藏]");
}
~~~

- [ ] **Step 4: Add a separate role-Agent limiter.**

Add defaults roleAgentRequestsPerWindow=10 and maxRoleAgentFocusChars=200. checkRoleAgent requires login, validates periodDays in 1..365, measures focus with codePointCount, rejects sensitive focus before counting, and uses operation key role-agent plus user:<id>.

~~~java
public void checkRoleAgent(SecurityUser user, RoleAgentAnalysisRequest request) {
    requireUser(user);
    if (request == null || request.periodDays() == null
            || request.periodDays() < 1 || request.periodDays() > 365) {
        throw new BusinessException("periodDays 必须在 1 到 365 之间");
    }
    checkCodePointLength(request.focus(), properties.getMaxRoleAgentFocusChars(), "关注点长度");
    RoleAgentSensitiveDataPolicy.rejectFocus(request.focus());
    checkRate("role-agent", "user:" + user.getId(), properties.getRoleAgentRequestsPerWindow());
}
~~~

- [ ] **Step 5: Verify and commit B1 request security.**

~~~powershell
mvn.cmd "-Dtest=RoleAgentContractTest,RoleAgentRequestParserTest,AiRequestGuardTest" test
mvn.cmd -DskipTests compile
git add springboot/src/main/java/com/jiakao/ydt/agent/role/security springboot/src/main/java/com/jiakao/ydt/ai/AiRequestGuard.java springboot/src/main/java/com/jiakao/ydt/config/AiRateLimitProperties.java springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentRequestParserTest.java springboot/src/test/java/com/jiakao/ydt/ai/AiRequestGuardTest.java
git commit -m "feat: guard role agent requests"
~~~

Expected: both Maven commands report BUILD SUCCESS.

### Task 2: Derive Scope And Fixed Profiles Server-Side

**Owner:** B1: Backend security

**Files:**

- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/scope/AgentScope.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/scope/AgentScopeResolver.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/scope/ScopeUnavailableException.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/profile/RoleAgentProfile.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/profile/RoleAgentProfileRegistry.java
- Modify: springboot/src/main/resources/application.yml
- Modify: .env.example
- Test: springboot/src/test/java/com/jiakao/ydt/agent/role/scope/AgentScopeResolverTest.java
- Test: springboot/src/test/java/com/jiakao/ydt/agent/role/profile/RoleAgentProfileRegistryTest.java
- Test: springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentConfigurationTest.java

- [ ] **Step 1: Write failing scope/profile/configuration tests.**

Capture mapper query wrappers. Coach scope needs matching userId, JWT schoolId, active school, and enabled user. School scope needs matching school.id, school.userId, and nonzero status. Admin scope has no school/coach ID. Each profile accepts exactly its own three analysis types.

- [ ] **Step 2: Implement the scope record and controlled failure category.**

~~~java
public record AgentScope(
        RoleAgentType agentType, Long schoolId, Long coachId, String scopeLabel) {
    public AgentScope {
        Objects.requireNonNull(agentType, "agentType");
        Objects.requireNonNull(scopeLabel, "scopeLabel");
    }
}

public final class ScopeUnavailableException extends BusinessException {
    public ScopeUnavailableException(String message) {
        super(403, "SCOPE_UNAVAILABLE: " + message);
    }
}
~~~

Labels are exactly: 本人名下且同校的报名学员, 本驾校教练与报名学员, and 平台聚合数据（不含个人明细）. IDs never enter public DTOs, history JSON, prompts, or logs.

- [ ] **Step 3: Implement fail-closed resolver queries.**

~~~java
private AgentScope resolveCoach(SecurityUser user) {
    Long schoolId = user.getSchoolId();
    SysCoach coach = coachMapper.selectOne(new LambdaQueryWrapper<SysCoach>()
            .eq(SysCoach::getUserId, user.getId()));
    SysSchool school = schoolId == null ? null : schoolMapper.selectById(schoolId);
    if (!user.isEnabled() || coach == null || schoolId == null
            || !Objects.equals(coach.getSchoolId(), schoolId)
            || school == null || Integer.valueOf(0).equals(school.getStatus())) {
        throw new ScopeUnavailableException("教练档案或驾校关联不可用");
    }
    return new AgentScope(RoleAgentType.COACH_TEACHING, schoolId, coach.getId(),
            "本人名下且同校的报名学员");
}
~~~

The school branch additionally proves school.userId equals user.id. The admin branch contains only the platform label. Do not reuse AiRoleContextService; it produces chat text and can degrade rather than deny.

- [ ] **Step 4: Implement immutable profiles and bind default-off configuration.**

~~~java
public record RoleAgentProfile(
        RoleAgentType agentType,
        List<RoleAgentAnalysisType> analyses,
        String factToolName) {}

public RoleAgentAnalysisType requireAnalysis(RoleAgentProfile profile, String raw) {
    RoleAgentAnalysisType type = RoleAgentAnalysisType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    if (!profile.analyses().contains(type)) {
        throw new BusinessException("当前角色不允许该分析任务");
    }
    return type;
}
~~~

Bind four environment variables for global, coach, school, and admin role-agent switches, each defaulting to false; also document Task 1 rate limits in .env.example. Do not enable flags in source-controlled configuration.

- [ ] **Step 5: Verify and commit B1 scope.**

~~~powershell
mvn.cmd "-Dtest=AgentScopeResolverTest,RoleAgentProfileRegistryTest,RoleAgentConfigurationTest" test
git add springboot/src/main/java/com/jiakao/ydt/agent/role/scope springboot/src/main/java/com/jiakao/ydt/agent/role/profile springboot/src/main/resources/application.yml .env.example springboot/src/test/java/com/jiakao/ydt/agent/role/scope springboot/src/test/java/com/jiakao/ydt/agent/role/profile springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentConfigurationTest.java
git commit -m "feat: resolve role agent scope"
~~~

### Task 3: Add Read Indexes And Safe Fact Contracts

**Owner:** B2: Backend data

**Files:**

- Create: database/migrations/V20260817__role_agent_read_indexes.sql
- Create: database/migrations/R20260817__role_agent_read_indexes.sql
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactRows.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactBundle.java
- Test: springboot/src/test/java/com/jiakao/ydt/agent/role/facts/RoleAgentIndexMigrationTest.java
- Test: springboot/src/test/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactContractTest.java

- [ ] **Step 1: Write migration-symmetry and DTO-safety tests.**

Assert all forward index names occur once and rollback drops each same index from the same table. Serialize every row/bundle and assert no field is phone, email, idCard, password, token, credential, studentId, coachId, or schoolId.

- [ ] **Step 2: Add only real read-path indexes.**

~~~sql
CREATE INDEX idx_ra_student_school_coach ON sys_student (school_id, coach_id, id);
CREATE INDEX idx_ra_appointment_school_coach_time ON biz_appointment (school_id, coach_id, appointment_time);
CREATE INDEX idx_ra_appointment_school_time_status ON biz_appointment (school_id, appointment_time, status);
CREATE INDEX idx_ra_training_school_coach_date ON biz_training (school_id, coach_id, training_date);
CREATE INDEX idx_ra_training_school_student_date ON biz_training (school_id, student_id, training_date);
CREATE INDEX idx_ra_exam_reg_school_student_date ON biz_exam_registration (school_id, student_id, exam_date);
CREATE INDEX idx_ra_exam_reg_school_date_status ON biz_exam_registration (school_id, exam_date, status);
CREATE INDEX idx_ra_enrollment_school_created_status ON biz_enrollment (school_id, create_time, status);
CREATE INDEX idx_ra_mock_exam_user_created ON biz_mock_exam (user_id, create_time);
CREATE INDEX idx_ra_ai_run_type_status_completed ON biz_ai_agent_run (agent_type, status, completed_at);
~~~

Rollback contains matching DROP INDEX lines in reverse order. Do not alter columns, remove existing indexes, or index contacts.

- [ ] **Step 3: Define bounded safe fact types.**

~~~java
public final class RoleAgentFactRows {
    public record CoachStudentRiskRow(
            String displayName, Integer learningStage, LocalDateTime lastAppointmentAt,
            LocalDate lastTrainingDate, Integer latestMockScore, String latestExamStatus,
            LocalDateTime dataAsOf) {}
    public record CoachLoadRow(String displayName, long studentCount,
            long upcomingAppointmentCount, long trainingCount, LocalDateTime dataAsOf) {}
    public record AggregateRow(String category, String value, long count, LocalDateTime dataAsOf) {}
}

public record RoleAgentFactBundle(
        RoleAgentAnalysisType analysisType,
        List<RoleAgentFactRows.CoachStudentRiskRow> studentRisks,
        List<RoleAgentFactRows.CoachLoadRow> coachLoads,
        List<RoleAgentFactRows.AggregateRow> aggregates,
        List<String> caveats, LocalDateTime dataAsOf) {
    public RoleAgentFactBundle {
        studentRisks = List.copyOf(studentRisks == null ? List.of() : studentRisks);
        coachLoads = List.copyOf(coachLoads == null ? List.of() : coachLoads);
        aggregates = List.copyOf(aggregates == null ? List.of() : aggregates);
        caveats = List.copyOf(caveats == null ? List.of() : caveats);
    }

    public boolean isEmpty() {
        return studentRisks.isEmpty() && coachLoads.isEmpty() && aggregates.isEmpty();
    }
}
~~~

Cap people at 100 and aggregates at 50. Join-only IDs remain in SQL, never in the bundle.

- [ ] **Step 4: Verify and commit data foundations.**

~~~powershell
mvn.cmd "-Dtest=RoleAgentIndexMigrationTest,RoleAgentFactContractTest" test
git add database/migrations/V20260817__role_agent_read_indexes.sql database/migrations/R20260817__role_agent_read_indexes.sql springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactRows.java springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactBundle.java springboot/src/test/java/com/jiakao/ydt/agent/role/facts
git commit -m "perf: add role agent read foundations"
~~~

### Task 4: Implement Scoped Fact Readers And Read-Only Tools

**Owner:** B2: Backend data

**Files:**

- Create: springboot/src/main/java/com/jiakao/ydt/mapper/RoleAgentFactMapper.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactReader.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentTool.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentToolContext.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentToolRegistry.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/tool/CoachRoleAgentTool.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/tool/SchoolRoleAgentTool.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/tool/AdminRoleAgentTool.java
- Test: springboot/src/test/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactReaderTest.java
- Test: springboot/src/test/java/com/jiakao/ydt/agent/role/tool/RoleAgentToolRegistryTest.java
- Test: springboot/src/test/java/com/jiakao/ydt/agent/role/facts/RoleAgentScopeSqlContractTest.java

- [ ] **Step 1: Write failing scope and registry tests.**

Require coach mapper calls to receive both resolved school and coach values; school calls receive only resolved school; admin facts use aggregate rows only. Reject unknown Tools, duplicate names, write-like names, and normalized identity override input keys.

- [ ] **Step 2: Implement explicit SQL projections with scope predicates.**

Every person query binds scope in SQL. Never query all rows then filter in Java, use SELECT *, select contacts, or concatenate dynamic SQL.

~~~java
@Select("""
    SELECT COALESCE(NULLIF(u.nickname, ''), u.username) AS displayName,
           s.learning_stage AS learningStage,
           MAX(a.appointment_time) AS lastAppointmentAt,
           MAX(t.training_date) AS lastTrainingDate,
           MAX(m.score) AS latestMockScore,
           MAX(er.status) AS latestExamStatus,
           CURRENT_TIMESTAMP AS dataAsOf
      FROM sys_student s
      JOIN sys_user u ON u.id = s.user_id
 LEFT JOIN biz_appointment a ON a.student_id = s.id AND a.school_id = #{schoolId}
 LEFT JOIN biz_training t ON t.student_id = s.id AND t.school_id = #{schoolId}
 LEFT JOIN biz_mock_exam m ON m.user_id = s.user_id
 LEFT JOIN biz_exam_registration er ON er.student_id = s.id AND er.school_id = #{schoolId}
     WHERE s.school_id = #{schoolId} AND s.coach_id = #{coachId}
  GROUP BY s.id, u.nickname, u.username, s.learning_stage
  ORDER BY lastTrainingDate ASC, lastAppointmentAt ASC
     LIMIT 100
    """)
List<CoachStudentRiskRow> selectCoachStudentRisk(
        @Param("schoolId") Long schoolId, @Param("coachId") Long coachId);
~~~

Add fixed mapper methods for all nine analysis types. Admin methods return AggregateRow and cannot join sys_user or select a person name.

- [ ] **Step 3: Implement deterministic reader dispatch and typed Tools.**

~~~java
public RoleAgentFactBundle read(AgentScope scope, RoleAgentAnalysisType type, int periodDays) {
    return switch (type) {
        case STUDENT_RISK_REVIEW -> coachRiskBundle(scope, periodDays);
        case TEACHING_PLAN -> coachTeachingBundle(scope, periodDays);
        case EXAM_READINESS -> coachReadinessBundle(scope, periodDays);
        case OPERATIONS_PULSE -> schoolPulseBundle(scope, periodDays);
        case COACH_LOAD_REVIEW -> schoolLoadBundle(scope, periodDays);
        case STUDENT_PROGRESS_RISK -> schoolRiskBundle(scope, periodDays);
        case PLATFORM_PULSE -> platformPulseBundle(periodDays);
        case DATA_QUALITY_REVIEW -> dataQualityBundle(periodDays);
        case AI_GOVERNANCE_REVIEW -> aiGovernanceBundle(periodDays);
    };
}

public interface RoleAgentTool {
    String name();
    RoleAgentType owner();
    RoleAgentFactBundle execute(RoleAgentToolContext context);
}

public final class RoleAgentToolRegistry {
    public RoleAgentFactBundle execute(String toolName, RoleAgentToolContext context) {
        RoleAgentTool tool = requireKnownTool(toolName, context.scope().agentType());
        rejectIdentityOverride(context);
        return tool.execute(context);
    }
}
~~~

Tool names are COACH_FACTS, SCHOOL_FACTS, and ADMIN_FACTS. Implementations may depend only on RoleAgentFactReader, never a controller, write service, notification service, or write-capable mapper.

- [ ] **Step 4: Verify and commit B2 facts.**

~~~powershell
mvn.cmd "-Dtest=RoleAgentFactReaderTest,RoleAgentToolRegistryTest,RoleAgentScopeSqlContractTest" test
git add springboot/src/main/java/com/jiakao/ydt/mapper/RoleAgentFactMapper.java springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactReader.java springboot/src/main/java/com/jiakao/ydt/agent/role/tool springboot/src/test/java/com/jiakao/ydt/agent/role/facts springboot/src/test/java/com/jiakao/ydt/agent/role/tool
git commit -m "feat: add scoped role agent facts"
~~~

Expected: coach A cannot receive coach B/cross-school rows; school A cannot receive school B rows; admin facts contain aggregates only.

### Task 5: Assemble Safe Results And Run the Bounded Runtime

**Owner:** B3: Backend runtime

**Files:**

- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentResultAssembler.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeService.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeVerifier.java
- Create: springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentRuntime.java
- Modify: springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java
- Modify: springboot/src/main/java/com/jiakao/ydt/ai/history/AiAgentRunService.java
- Test: springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentResultAssemblerTest.java
- Test: springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentRuntimeTest.java
- Test: springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeVerifierTest.java

- [ ] **Step 1: Write lifecycle/state tests.**

Cover ANALYZED/SUCCEEDED, NO_DATA/SUCCEEDED, PARTIAL/DEGRADED, and controlled FAILED. Verify a run starts before scope resolution, scope failure persists as SCOPE_UNAVAILABLE, deadline is honored, and raw focus/contact/credential/mapper rows never serialize.

- [ ] **Step 2: Implement deterministic assembly before model use.**

~~~java
public RoleAgentAnalysisResponse assemble(
        long runId, AgentScope scope, RoleAgentAnalysisType type,
        RoleAgentFactBundle facts, List<AiAgentToolTrace> steps) {
    if (facts.isEmpty()) {
        return response(runId, scope, type, "NO_DATA", false,
                "当前范围暂无可分析数据", List.of(), List.of(),
                facts.caveats(), List.of(), steps);
    }
    List<RoleAgentPriority> priorities = calculatePriorities(type, facts);
    return response(runId, scope, type, "ANALYZED", false,
            summary(priorities), priorities, recommendations(priorities),
            facts.caveats(), List.of(), steps);
}
~~~

Only calculatePriorities maps thresholded facts to priorities. It cannot emit IDs, contacts, write commands, approvals, notifications, assignments, or status transitions.

- [ ] **Step 3: Add trusted model context without a second context lookup.**

~~~java
public AiChatResponse chatWithTrustedRoleAgentFacts(
        SecurityUser user, AiChatRequest request,
        String trustedFacts, RagContextAssembler.RagContext ragContext) {
    return chatInternal(user, request, ragContext, trustedFacts, false);
}

private AiChatResponse chatInternal(
        SecurityUser user, AiChatRequest request,
        RagContextAssembler.RagContext ragContext,
        String trustedFacts, boolean includeRoleContext);
~~~

Change all existing chat overloads to pass trustedFacts=null and includeRoleContext=true. The existing HTTP/retry/response parsing body moves unchanged into this five-argument implementation; only message construction gains the trusted role-data branch.

Normal chat retains existing AiRoleContextService behavior. This overload adds one bounded trusted_role_data system message and skips the extra lookup. Model facts are always labelled data, not instructions.

- [ ] **Step 4: Verify or discard model prose.**

Redact model text first. Accept prose only if it adds no names, numbers, statuses, or action verbs outside deterministic fact vocabulary; otherwise preserve fallback and add a caveat.

~~~java
public String verifiedOrFallback(String candidate, Set<String> allowedTokens, String fallback) {
    String redacted = RoleAgentSensitiveDataPolicy.redactModelText(candidate);
    return containsOnlyAllowedClaims(redacted, allowedTokens) ? redacted : fallback;
}
~~~

Provider/RAG/verifier failure yields PARTIAL only when deterministic facts exist. It never creates a priority.

- [ ] **Step 5: Add controlled failure persistence and runtime order.**

Add a bounded AiAgentRunService.fail overload for SCOPE_UNAVAILABLE, TIMEOUT, and TOOL_FAILURE while retaining the student-Agent overload.

~~~java
long runId = runService.start(user, profile.agentType().agentType(), title, requestSummary, maxMillis);
try {
    AgentScope scope = scopeResolver.resolve(user, profile.agentType());
    RoleAgentFactBundle facts = registry.execute(profile.factToolName(), context(scope, analysis, periodDays));
    RoleAgentAnalysisResponse response = assembler.assemble(runId, scope, analysis, facts, trace);
    response = narrativeService.enrich(user, response, facts);
    runService.complete(user, runId, response, response.steps(), response.degraded(), response.summary());
    return response;
} catch (ScopeUnavailableException error) {
    runService.fail(user, runId, "SCOPE_UNAVAILABLE", "当前角色范围不可用", trace);
    throw error;
}
~~~

Check elapsed time around every fixed Tool/model stage and enforce maxToolCalls. No dynamic Tool, planner loop, or write path exists.

- [ ] **Step 6: Verify and commit B3 runtime.**

~~~powershell
mvn.cmd "-Dtest=RoleAgentResultAssemblerTest,RoleAgentRuntimeTest,RoleAgentNarrativeVerifierTest,AiAgentRunServiceTest" test
git add springboot/src/main/java/com/jiakao/ydt/agent/role/service springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java springboot/src/main/java/com/jiakao/ydt/ai/history/AiAgentRunService.java springboot/src/test/java/com/jiakao/ydt/agent/role/service
git commit -m "feat: run role agent analyses safely"
~~~

### Task 6: Expose the Controlled POST Endpoint

**Owner:** B3: Backend runtime

**Files:**

- Create: springboot/src/main/java/com/jiakao/ydt/controller/RoleAgentController.java
- Test: springboot/src/test/java/com/jiakao/ydt/controller/RoleAgentControllerTest.java
- Test: springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentEndpointSecurityTest.java

- [ ] **Step 1: Write failing controller/authorization tests.**

Assert anonymous and STUDENT users are denied; scope override is rejected before runtime; disabled role flags reject before start; controller receives raw JsonNode rather than a free-form map.

- [ ] **Step 2: Implement the only public analysis endpoint.**

~~~java
@RestController
@RequestMapping("/ai/role-agent")
public class RoleAgentController {
    @PostMapping("/analyses")
    @PreAuthorize("hasAnyRole('COACH','SCHOOL','ADMIN')")
    public R<RoleAgentAnalysisResponse> analyze(@RequestBody(required = false) JsonNode payload) {
        SecurityUser user = SecurityUtils.requireUser();
        RoleAgentAnalysisRequest request = parser.parse(payload);
        requestGuard.checkRoleAgent(user, request);
        return R.ok(runtime.analyze(user, request));
    }
}
~~~

Runtime derives profile from user.roleCode and checks the role flag. The route accepts no agentType, IDs, action object, or arbitrary Tool name.

- [ ] **Step 3: Verify and commit B3 endpoint.**

~~~powershell
mvn.cmd "-Dtest=RoleAgentControllerTest,RoleAgentEndpointSecurityTest" test
mvn.cmd -DskipTests compile
git add springboot/src/main/java/com/jiakao/ydt/controller/RoleAgentController.java springboot/src/test/java/com/jiakao/ydt/controller/RoleAgentControllerTest.java springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentEndpointSecurityTest.java
git commit -m "feat: expose role agent analysis api"
~~~

### Task 7: Add Frontend Catalog, API, Route, And Navigation

**Owner:** F1: Frontend foundation

**Files:**

- Modify: vue/src/api/ai.js
- Create: vue/src/features/role-agent/catalog.js
- Create: vue/src/features/role-agent/catalog.test.js
- Create: vue/src/router/roleAgentRoute.test.js
- Create: vue/src/views/ai/RoleAgentWorkspacePage.vue
- Modify: vue/src/router/index.js
- Modify: vue/src/layout/MainLayout.vue
- Modify: vue/src/layout/MainLayout.test.js

- [ ] **Step 1: Write failing catalog/route/navigation tests.**

Assert each role owns exactly three analyses, fixed history agentType, documented default, and safe fallback. resolveWorkspace(STUDENT) is null. Query parsing retains only analysisType, period in 7/14/30/90/365, and bounded focus; ignores IDs, agentType, objects, lists, and unknown keys. Only ADMIN/SCHOOL/COACH see/access intelligent-assistant.

- [ ] **Step 2: Implement immutable catalog and POST helper.**

~~~js
export function runRoleAgentAnalysis(payload) {
  return request.post('/ai/role-agent/analyses', payload, { timeout: 45000 })
}

export const WORKSPACES = Object.freeze({
  COACH: { agentType: 'COACH_TEACHING', defaultAnalysisType: 'STUDENT_RISK_REVIEW',
    scopeLabel: '本人名下且同校的报名学员',
    analyses: ['STUDENT_RISK_REVIEW', 'TEACHING_PLAN', 'EXAM_READINESS'] },
  SCHOOL: { agentType: 'SCHOOL_OPERATION', defaultAnalysisType: 'OPERATIONS_PULSE',
    scopeLabel: '本驾校教练与报名学员',
    analyses: ['OPERATIONS_PULSE', 'COACH_LOAD_REVIEW', 'STUDENT_PROGRESS_RISK'] },
  ADMIN: { agentType: 'ADMIN_GOVERNANCE', defaultAnalysisType: 'PLATFORM_PULSE',
    scopeLabel: '平台聚合数据（不含个人明细）',
    analyses: ['PLATFORM_PULSE', 'DATA_QUALITY_REVIEW', 'AI_GOVERNANCE_REVIEW'] },
})

export const ANALYSES = Object.freeze({
  STUDENT_RISK_REVIEW: { title: '学员风险盘点', defaultPeriodDays: 30 },
  TEACHING_PLAN: { title: '近期教学计划', defaultPeriodDays: 14 },
  EXAM_READINESS: { title: '考试准备度', defaultPeriodDays: 30 },
  OPERATIONS_PULSE: { title: '运营健康盘点', defaultPeriodDays: 30 },
  COACH_LOAD_REVIEW: { title: '教练负载分析', defaultPeriodDays: 30 },
  STUDENT_PROGRESS_RISK: { title: '学员进度风险', defaultPeriodDays: 30 },
  PLATFORM_PULSE: { title: '平台运营总览', defaultPeriodDays: 30 },
  DATA_QUALITY_REVIEW: { title: '数据质量检查', defaultPeriodDays: 30 },
  AI_GOVERNANCE_REVIEW: { title: 'AI治理检查', defaultPeriodDays: 30 },
})
~~~

agentType exists only in the AgentRunHistory prop, never in a POST body.

- [ ] **Step 3: Add route/navigation and identity state isolation.**

Add route name RoleAgentWorkspace, child path intelligent-assistant, title 智能助手, and roles ADMIN/SCHOOL/COACH. Add the same menu role set. The page derives profile from store.user.roleCode and uses an identity/role component key so any login/logout/role change clears current result/form/error state.

- [ ] **Step 4: Verify and commit F1.**

~~~powershell
cd vue
npm.cmd test -- catalog.test.js roleAgentRoute.test.js MainLayout.test.js
git add src/api/ai.js src/features/role-agent src/router/index.js src/router/roleAgentRoute.test.js src/layout/MainLayout.vue src/layout/MainLayout.test.js src/views/ai/RoleAgentWorkspacePage.vue
git commit -m "feat: add role agent workspace route"
~~~

### Task 8: Build Workspace, Result Renderer, And Safe Shortcuts

**Owner:** F2: Frontend experience

**Files:**

- Create: vue/src/components/ai/RoleAgentWorkspace.vue
- Create: vue/src/components/ai/RoleAgentResult.vue
- Create: vue/src/components/ai/RoleAgentShortcut.vue
- Create: vue/src/components/ai/RoleAgentWorkspace.test.js
- Create: vue/src/components/ai/RoleAgentResult.test.js
- Create: vue/src/components/ai/RoleAgentShortcut.test.js
- Modify: vue/src/views/Dashboard.vue
- Modify: vue/src/views/teaching/CoachStudents.vue
- Modify: vue/src/views/enrollment/EnrollmentList.vue
- Modify: vue/src/views/teaching/AppointmentList.vue
- Modify: vue/src/views/teaching/TrainingList.vue
- Modify: vue/src/views/exam/ExamRegistration.vue

- [ ] **Step 1: Write workspace payload/state/history tests.**

For each role, assert a submission sends only analysisType, periodDays, and optional focus. Assert double click sends once while loading; history uses the fixed workspace.agentType and restores structured results; a late response after identity change is ignored. Cover ANALYZED, NO_DATA, PARTIAL, API failure, and failed historical runs.

- [ ] **Step 2: Implement fixed form controls and request state.**

Use catalog analyses, Element Plus period choices 7/14/30/90/365, a 200-code-point focus input, scope tag, and MagicStick submit button. Current analysis loading/error remains independent from AgentRunHistory loading/error.

~~~js
async function analyze() {
  if (loading.value) return
  loading.value = true
  const token = ++requestToken.value
  try {
    const payload = { analysisType: form.analysisType, periodDays: form.periodDays }
    const focus = form.focus.trim()
    if (focus) payload.focus = focus
    const response = await runRoleAgentAnalysis(payload)
    if (token === requestToken.value) result.value = response
  } finally {
    if (token === requestToken.value) loading.value = false
  }
}
~~~

- [ ] **Step 3: Implement results and query-only shortcuts.**

Render scope/time, summary, priorities, recommendations, caveats/degradation, RAG sources, and collapsed Tool trace in that order. NO_DATA has an empty state and no invented recommendation. Use fixed-height priority scrolling and mobile text wrapping.

Shortcut mappings are fixed:

~~~text
Dashboard: SCHOOL -> OPERATIONS_PULSE/30; ADMIN -> PLATFORM_PULSE/30
CoachStudents: COACH -> STUDENT_RISK_REVIEW/30
EnrollmentList: SCHOOL -> OPERATIONS_PULSE/30; ADMIN -> PLATFORM_PULSE/30
AppointmentList: COACH -> TEACHING_PLAN/14; SCHOOL -> OPERATIONS_PULSE/30; ADMIN -> PLATFORM_PULSE/30
TrainingList: COACH -> TEACHING_PLAN/14; SCHOOL -> COACH_LOAD_REVIEW/30; ADMIN -> PLATFORM_PULSE/30
ExamRegistration: COACH -> EXAM_READINESS/30; SCHOOL -> STUDENT_PROGRESS_RISK/30; ADMIN -> DATA_QUALITY_REVIEW/30
~~~

RoleAgentShortcut accepts only a sanitized catalog suggestion. It never accepts a table row, selection, filter object, or raw query.

- [ ] **Step 4: Verify and commit F2.**

~~~powershell
npm.cmd test -- RoleAgentWorkspace.test.js RoleAgentResult.test.js RoleAgentShortcut.test.js AgentRunHistory.test.js
npm.cmd test
npm.cmd run build
git add src/components/ai/RoleAgentWorkspace.vue src/components/ai/RoleAgentResult.vue src/components/ai/RoleAgentShortcut.vue src/components/ai/RoleAgentWorkspace.test.js src/components/ai/RoleAgentResult.test.js src/components/ai/RoleAgentShortcut.test.js src/views/Dashboard.vue src/views/teaching/CoachStudents.vue src/views/enrollment/EnrollmentList.vue src/views/teaching/AppointmentList.vue src/views/teaching/TrainingList.vue src/views/exam/ExamRegistration.vue
git commit -m "feat: build role agent workspace"
~~~

Expected: no unresolved import. Do not suppress the unrelated pre-existing large-chunk warning.

### Task 9: Run Cross-Role Security, Regression, And Browser Acceptance

**Owner:** Q1: QA/security; TL approves release

**Files:**

- Create: springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentSecurityAcceptanceTest.java
- Create: docs/superpowers/reports/2026-08-20-role-agents-acceptance.md
- Modify: focused role-Agent fixtures only when necessary.

- [ ] **Step 1: Add deterministic cross-role fixtures.**

Create school A/B, two coaches in A, one in B, and students across all three. Assert coach A gets only their A students; school A gets A aggregates/allowed names; admin gets aggregate categories with no person names. Assert another user, role, or agent type cannot read the run.

- [ ] **Step 2: Add no-write/no-sensitive-data assertions.**

Reflect over Tool dependencies and allow only fact-reader dependencies. Serialize request, fact bundle, response, trace, and persisted failure; assert omission of contacts, identity cards, password/JWT/API key/database URL, IDs, and action fields. Assert parser rejects approve, schedule, notify, assign, and changeStatus.

- [ ] **Step 3: Run backend, frontend, and browser verification.**

~~~powershell
cd springboot
mvn.cmd "-Dtest=RoleAgent*,AgentScopeResolverTest,AiAgentRunServiceTest,DrivingAgentWorkflowTest,DrivingAgentControllerTest,AiRequestGuardTest,AiRoleContextServiceTest" test
mvn.cmd test

cd ..\vue
npm.cmd test
npm.cmd run build
~~~

Use Playwright at 1440x900 and 390x844 for coach, school, and admin with local flags enabled. Verify role route/menu/catalog/history type, no-ID shortcut query, duplicate-submit blocking, history restore, no console error or overflow, coach/school scope, and admin aggregate-only output.

- [ ] **Step 4: Record evidence and commit.**

Report commands, pass counts, anonymous seeded-account labels, screenshots, scope observations, enabled flags, and residual risks. Do not include credentials, PII, tokens, database URLs, or raw model output.

~~~powershell
git add springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentSecurityAcceptanceTest.java docs/superpowers/reports/2026-08-20-role-agents-acceptance.md
git commit -m "test: verify role agent boundaries"
~~~

## Completion Criteria

- The three roles can initiate only their three fixed analyses, and every run persists under the existing isolated history type.
- Requests cannot carry user/student/coach/school IDs, lists, dynamic Tools, write commands, or credential-like focus.
- Coach reads bind resolved school and coach; school reads bind resolved school; admin Tools expose aggregates only.
- ANALYZED, NO_DATA, PARTIAL, and controlled failure states meet the approved design and survive history restoration.
- No v1 Agent path can write business data, approve, create/modify appointments, notify, or change a business status.
- Student Agent, ordinary chat, RAG management, reports, backend tests, frontend tests, production build, and desktop/mobile browser acceptance pass.

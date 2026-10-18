# Role Agent 业务分析 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将教练、驾校、管理员 Agent 升级为基于真实业务数据的 Planner、Executor、Replanner、多 Tool 分析，并输出口语化结论。

**Architecture:** 保留现有角色 Scope、权限隔离、事实脱敏、结果装配和运行历史；把当前每个角色的单一事实 Tool 扩展为服务端白名单计划。Planner 只由服务端根据角色和分析类型生成计划，Executor 顺序执行本地只读 Tool，空结果或可恢复失败最多由 Replanner 重试一次；权限失败、超时和普通失败有明确状态，不能把越权当成可重试数据错误。最终先生成确定性事实结论，再用可选模型润色，超时或校验失败时回退模板。当前不接入虚构 MCP 服务，但每个本地 Tool 保持稳定名称、输入和输出边界，未来可在同一契约外包给真实 MCP provider。

**Tech Stack:** Spring Boot 3.2, Java 17, MyBatis-Plus, MySQL, JUnit 5, Mockito, Vue 3, Vitest.

---

## Scope and Working-Tree Rules

本计划只覆盖角色 Agent。普通 AI 对话、学员考试和学员 Agent 使用 `2026-09-08-ai-chat-exam-reliability.md`；首页评价自动轮播使用 `2026-09-08-home-review-carousel.md`。

当前代码已经有 `RoleAgentRuntime`、`RoleAgentFactReader`、`RoleAgentToolRegistry`、`RoleAgentNarrativeService` 和 `RoleAgentSituationAssembler`。执行时在这些边界上扩展，不删除已有的权限和脱敏测试。只编辑本计划 File Map 中的文件，不重置工作区或提交无关改动。后文所有 Planner、Executor、Replanner、FactBundle 和汇总方法签名均为本计划的固定契约；跨测试 fixture 统一使用 File Map 中定义的 `RoleAgentTestFixtures` 公共方法。

当前数据库没有独立的细粒度理论刷题日志表，因此“理论练习情况”只基于现有 `biz_mock_exam`、`biz_wrong_book`、`biz_question` 数据。摘要必须写清覆盖范围，不能把模拟考试次数说成全部刷题次数。

## File Map

- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentPlan.java` - 不可变白名单计划。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentStep.java` - 单个 Tool 步骤。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/planner/RoleAgentPlanner.java` - 角色任务到 Tool 计划的确定性映射。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/executor/RoleAgentExecutor.java` - 顺序 Tool 执行、限流和 deadline。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/replanner/RoleAgentReplanner.java` - 失败或空结果的一次受限重试。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeTemplates.java` - 无模型时的口语化摘要。
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentAnalysisType.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/profile/RoleAgentProfile.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/profile/RoleAgentProfileRegistry.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactRows.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactBundle.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/mapper/RoleAgentFactMapper.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactReader.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/security/RoleAgentRequestParser.java` - 保持公开请求只接收 `analysisType`、`periodDays`、`focus`，不新增客户端 `subject`。
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentToolContext.java` - 添加服务端拥有的 `retry` 标记。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/CoachTheoryStatsTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/CoachTheoryWeaknessTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/CoachReadinessTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/SchoolCoachReviewsTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/SchoolStudentTheoryTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/SchoolEnrollmentFunnelTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/SchoolCoachLoadTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/AdminOnboardingTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/AdminEnrollmentTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/AdminDataQualityTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/AdminAiGovernanceTool.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentTool.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentToolRegistry.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentRuntime.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentResultAssembler.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentSituationAssembler.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeVerifier.java`
- Modify: `vue/src/components/ai/RoleAgentResult.vue`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentTestFixtures.java` - 定义跨测试复用的计划、请求、事实和执行结果 fixture。
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentContractTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentEndpointSecurityTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentSecurityAcceptanceTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentRequestParserTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/profile/RoleAgentProfileRegistryTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactContractTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactReaderTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/facts/RoleAgentScopeSqlContractTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentRuntimeTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentResultAssemblerTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentSituationAssemblerTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeServiceTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeVerifierTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/tool/RoleAgentToolRegistryTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/role/planner/RoleAgentPlannerTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/role/executor/RoleAgentExecutorTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/role/replanner/RoleAgentReplannerTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/role/tool/RoleAgentBusinessToolTest.java`
- Modify: `vue/src/components/ai/RoleAgentResult.test.js`

## Task 1: Define Plans and Whitelist Tools

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentPlan.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentStep.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/planner/RoleAgentPlanner.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/profile/RoleAgentProfile.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/profile/RoleAgentProfileRegistry.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentToolRegistry.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/role/planner/RoleAgentPlannerTest.java`

- [x] **Step 1: Write the failing contract test**

Assert the existing analysis names map to fixed Tool plans. `periodDays` is part of the server-owned plan; there is no client-selectable `subject` because the theory Tools always cover both subject one and subject four:

~~~java
assertThat(planner.plan(RoleAgentType.COACH_TEACHING,
        RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 30).toolNames())
        .containsExactly("COACH_THEORY_STATS", "COACH_THEORY_WEAKNESS", "COACH_READINESS");
assertThat(planner.plan(RoleAgentType.SCHOOL_OPERATION,
        RoleAgentAnalysisType.OPERATIONS_PULSE, 30).toolNames())
        .containsExactly("SCHOOL_COACH_REVIEWS", "SCHOOL_STUDENT_THEORY",
                "SCHOOL_ENROLLMENT_FUNNEL");
assertThat(planner.plan(RoleAgentType.ADMIN_GOVERNANCE,
        RoleAgentAnalysisType.PLATFORM_PULSE, 30).toolNames())
        .containsExactly("ADMIN_ONBOARDING", "ADMIN_ENROLLMENT");
assertThatThrownBy(() -> planner.plan(RoleAgentType.COACH_TEACHING,
        RoleAgentAnalysisType.PLATFORM_PULSE, 30)).isInstanceOf(BusinessException.class);
~~~

Also test that caller-provided Tool names, identity fields and arbitrary SQL are rejected.

- [x] **Step 2: Run the RED test**

~~~powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=RoleAgentPlannerTest,RoleAgentContractTest' test
~~~

Expected: compilation fails because the plan and planner classes are absent.

- [x] **Step 3: Implement the immutable contracts**

~~~java
public record RoleAgentPlan(
        RoleAgentType role,
        RoleAgentAnalysisType analysisType,
        int periodDays,
        List<RoleAgentStep> steps,
        int replanningRound) {
    public RoleAgentPlan {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(analysisType, "analysisType");
        if (analysisType.roleAgentType() != role || periodDays < 1 || periodDays > 365
                || replanningRound < 0 || replanningRound > 1) {
            throw new IllegalArgumentException("invalid role-Agent plan");
        }
        steps = List.copyOf(steps == null ? List.of() : steps);
        if (steps.isEmpty() || steps.stream().anyMatch(step -> step == null)) {
            throw new IllegalArgumentException("role-Agent plan must contain steps");
        }
    }

    public List<String> toolNames() {
        return steps.stream().map(RoleAgentStep::toolName).toList();
    }
}

public record RoleAgentStep(String toolName, Map<String, Object> input) {
    public RoleAgentStep {
        Objects.requireNonNull(toolName, "toolName");
        input = Map.copyOf(input == null ? Map.of() : input);
        if (!input.keySet().stream().allMatch(key -> key.equals("periodDays") || key.equals("retry"))) {
            throw new IllegalArgumentException("unsupported role-Agent step input");
        }
    }

    public boolean retry() {
        return Boolean.TRUE.equals(input.get("retry"));
    }
}
~~~

Implement `RoleAgentPlanner` as a Spring `@Component` with exactly this public method:

~~~java
public RoleAgentPlan plan(RoleAgentType role, RoleAgentAnalysisType analysisType, int periodDays)
~~~

It validates that the analysis belongs to the role, creates one `RoleAgentStep` per fixed Tool with `Map.of("periodDays", periodDays, "retry", false)`, sets `replanningRound=0`, and never accepts a caller-supplied Tool list or map. `RoleAgentPlannerTest` must assert the exact step inputs and that all nine analysis types have a mapping.

Change `RoleAgentToolContext` to carry the server-owned retry flag while keeping a three-argument compatibility constructor for existing callers:

~~~java
public record RoleAgentToolContext(
        AgentScope scope,
        RoleAgentAnalysisType analysisType,
        int periodDays,
        boolean retry) {
    public RoleAgentToolContext(
            AgentScope scope, RoleAgentAnalysisType analysisType, int periodDays) {
        this(scope, analysisType, periodDays, false);
    }

    public RoleAgentToolContext forRetry(boolean retry) {
        return new RoleAgentToolContext(scope, analysisType, periodDays, retry);
    }
}
~~~

Extend `RoleAgentProfile` with an immutable allowed Tool set while retaining the current fact-tool accessor and three-argument constructor for compatibility:

~~~java
public record RoleAgentProfile(
        RoleAgentType agentType,
        List<RoleAgentAnalysisType> analyses,
        String factToolName,
        Set<String> allowedToolNames) {
    public RoleAgentProfile(
            RoleAgentType agentType,
            List<RoleAgentAnalysisType> analyses,
            String factToolName) {
        this(agentType, analyses, factToolName, Set.of(factToolName));
    }

    public RoleAgentProfile {
        allowedToolNames = Set.copyOf(allowedToolNames == null ? Set.of() : allowedToolNames);
    }
}
~~~

The registry must populate the role profiles with only their owned concrete Tools plus that role's legacy alias: coach has 3 concrete Tools + `COACH_FACTS`, school has 4 + `SCHOOL_FACTS`, and admin has 4 + `ADMIN_FACTS`. Keep all nine public analysis names and make `RoleAgentProfileRegistry.allowedTools(profile)` return an immutable set used by the registry and Planner tests. Do not place another role's Tool in a profile whitelist.

- [x] **Step 4: Implement the deterministic mappings**

Use exactly these plans:

~~~java
case STUDENT_RISK_REVIEW, TEACHING_PLAN, EXAM_READINESS ->
        List.of("COACH_THEORY_STATS", "COACH_THEORY_WEAKNESS", "COACH_READINESS");
case OPERATIONS_PULSE ->
        List.of("SCHOOL_COACH_REVIEWS", "SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL");
case COACH_LOAD_REVIEW -> List.of("SCHOOL_COACH_REVIEWS", "SCHOOL_COACH_LOAD");
case STUDENT_PROGRESS_RISK -> List.of("SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL");
case PLATFORM_PULSE -> List.of("ADMIN_ONBOARDING", "ADMIN_ENROLLMENT");
case DATA_QUALITY_REVIEW -> List.of("ADMIN_DATA_QUALITY");
case AI_GOVERNANCE_REVIEW -> List.of("ADMIN_AI_GOVERNANCE");
~~~

Plan inputs may contain only server-created `periodDays` and `retry`; remove `subject` from this contract because each theory query is explicitly restricted to `m.subject IN (1, 4)`. The request parser must reject a client `subject`, IDs, SQL, free-form Tool names and write verbs. `retry` is added only by `RoleAgentReplanner`, never trusted from JSON.

- [x] **Step 5: Register fixed Tools and run tests**

Register the new names and retain `COACH_FACTS`, `SCHOOL_FACTS` and `ADMIN_FACTS` as compatibility aliases. Enforce owner, analysis role, duplicate names and read-only names.

~~~powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=RoleAgentPlannerTest,RoleAgentContractTest,RoleAgentToolRegistryTest' test
~~~

Expected: PASS.

## Task 2: Add Scope-Bound Business Facts

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactRows.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactBundle.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/mapper/RoleAgentFactMapper.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactReader.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/role/tool/RoleAgentBusinessToolTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactReaderTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/facts/RoleAgentScopeSqlContractTest.java`

- [x] **Step 1: Write failing fact and SQL tests**

Create fixtures for subject-one and subject-four records, coach ratings, school enrollment status and platform monthly counts. Verify only display-safe fields are returned:

~~~java
assertThat(row.displayName()).isEqualTo("张**");
assertThat(row.subject()).isIn(1, 4);
assertThat(row.attempts()).isEqualTo(6);
assertThat(row.averageScore()).isEqualTo(new BigDecimal("82.5"));
assertThat(row.wrongQuestionCount()).isEqualTo(3);
~~~

Reflect over all new `@Select` statements. Coach SQL must contain both `s.school_id = #{schoolId}` and `s.coach_id = #{coachId}`; school SQL must contain `school_id = #{schoolId}`; admin SQL must be aggregate-only. Reject phone, email, ID-card, password, token, remark and applicant name columns.

- [x] **Step 2: Run the RED tests**

~~~powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=RoleAgentFactReaderTest,RoleAgentScopeSqlContractTest,RoleAgentBusinessToolTest' test
~~~

Expected: compilation fails for the new records and mapper methods.

- [x] **Step 3: Add typed safe projections**

Extend `RoleAgentFactRows` with:

~~~java
public record TheoryPracticeRow(
        String displayName,
        Integer subject,
        long attempts,
        BigDecimal averageScore,
        Integer latestScore,
        BigDecimal passRate,
        long wrongQuestionCount,
        LocalDateTime lastPracticeAt,
        LocalDateTime dataAsOf) {}

public record CoachReviewRow(
        String displayName,
        long reviewCount,
        BigDecimal averageCoachStars,
        BigDecimal recentAverageCoachStars,
        LocalDateTime dataAsOf) {}
~~~

Compact constructors normalize display names with the existing sensitive-data policy, accept only subjects 1 and 4, bound numeric values and expose no internal IDs. Extend `RoleAgentFactBundle` to this canonical eight-field shape and retain a constructor matching current six-field fixtures:

~~~java
public record RoleAgentFactBundle(
        RoleAgentAnalysisType analysisType,
        List<RoleAgentFactRows.CoachStudentRiskRow> studentRisks,
        List<RoleAgentFactRows.CoachLoadRow> coachLoads,
        List<RoleAgentFactRows.AggregateRow> aggregates,
        List<RoleAgentFactRows.TheoryPracticeRow> theoryPractice,
        List<RoleAgentFactRows.CoachReviewRow> coachReviews,
        List<String> caveats,
        LocalDateTime dataAsOf) {
    public RoleAgentFactBundle(
            RoleAgentAnalysisType analysisType,
            List<RoleAgentFactRows.CoachStudentRiskRow> studentRisks,
            List<RoleAgentFactRows.CoachLoadRow> coachLoads,
            List<RoleAgentFactRows.AggregateRow> aggregates,
            List<String> caveats,
            LocalDateTime dataAsOf) {
        this(analysisType, studentRisks, coachLoads, aggregates,
                List.of(), List.of(), caveats, dataAsOf);
    }
}
~~~

The canonical constructor caps `studentRisks + coachLoads + theoryPractice + coachReviews` at 100 person rows, aggregates at 50 and caveats at 10, and `isEmpty()` must include the two new typed lists. It must preserve the existing sensitive-data redaction and reject a null `analysisType`.

- [x] **Step 4: Add explicit MyBatis queries**

Use the existing tables `biz_mock_exam`, `biz_wrong_book`, `biz_question`, `biz_review`, `biz_enrollment`, `sys_student`, `sys_coach`, `sys_school` and `sys_user`. Group theory records by student and subject. The coach query must preserve both Scope predicates:

~~~java
@Select("""
    SELECT COALESCE(NULLIF(u.nickname, ''), u.username) AS displayName,
           m.subject AS subject,
           COUNT(m.id) AS attempts,
           AVG(m.score) AS averageScore,
           (SELECT m2.score
              FROM biz_mock_exam m2
             WHERE m2.user_id = s.user_id
               AND m2.subject = m.subject
               AND m2.create_time >= #{from}
             ORDER BY m2.create_time DESC, m2.id DESC
             LIMIT 1) AS latestScore,
           AVG(CASE WHEN m.score >= 90 THEN 1.0 ELSE 0.0 END) * 100 AS passRate,
           (SELECT COUNT(*)
              FROM biz_wrong_book wb
              JOIN biz_question wq ON wq.id = wb.question_id
             WHERE wb.user_id = s.user_id
               AND wq.subject = m.subject) AS wrongQuestionCount,
           MAX(m.create_time) AS lastPracticeAt,
           CURRENT_TIMESTAMP AS dataAsOf
      FROM sys_student s
      JOIN sys_user u ON u.id = s.user_id
      JOIN biz_mock_exam m ON m.user_id = s.user_id
     WHERE s.school_id = #{schoolId}
       AND s.coach_id = #{coachId}
       AND m.subject IN (1, 4)
       AND m.create_time >= #{from}
  GROUP BY s.id, u.nickname, u.username, m.subject
  ORDER BY s.id, m.subject
     LIMIT 200
    """)
List<TheoryPracticeRow> selectCoachTheoryPractice(
        @Param("schoolId") Long schoolId,
        @Param("coachId") Long coachId,
        @Param("from") LocalDateTime from);
~~~

Do not use `MAX(score)` as latest score. Use an ordered subquery or separate latest-row query. Add school equivalents, coach review aggregation, enrollment status aggregation, and four admin aggregate readers: `ADMIN_ONBOARDING` counts schools/coaches/students by onboarding state, `ADMIN_ENROLLMENT` groups enrollment status, `ADMIN_DATA_QUALITY` reports missing relationships or stale records, and `ADMIN_AI_GOVERNANCE` reports only AI/RAG request/index status. Select no contact, credential, applicant or personal ID fields.

- [x] **Step 5: Dispatch fixed Tool names**

Add explicit reader dispatch for every concrete Tool:

~~~java
public RoleAgentFactBundle read(String toolName, AgentScope scope,
        RoleAgentAnalysisType type, int periodDays, boolean retry) {
    validateToolScope(toolName, scope, type, periodDays);
    return switch (toolName) {
        case "COACH_THEORY_STATS" -> coachTheoryStats(scope, periodDays);
        case "COACH_THEORY_WEAKNESS" -> coachTheoryWeakness(scope, periodDays);
        case "COACH_READINESS" -> coachReadiness(scope, periodDays);
        case "SCHOOL_COACH_REVIEWS" -> schoolCoachReviews(scope, periodDays);
        case "SCHOOL_STUDENT_THEORY" -> schoolStudentTheory(scope, periodDays);
        case "SCHOOL_ENROLLMENT_FUNNEL" -> schoolEnrollment(scope, periodDays);
        case "SCHOOL_COACH_LOAD" -> schoolCoachLoad(scope, periodDays);
        case "ADMIN_ONBOARDING" -> adminOnboarding(periodDays);
        case "ADMIN_ENROLLMENT" -> adminEnrollment(periodDays);
        case "ADMIN_DATA_QUALITY" -> adminDataQuality(periodDays);
        case "ADMIN_AI_GOVERNANCE" -> adminAiGovernance(periodDays);
        default -> readLegacyFact(toolName, scope, type, periodDays);
    };
}
~~~

Keep the existing three-argument method as a compatibility wrapper:

~~~java
public RoleAgentFactBundle read(AgentScope scope, RoleAgentAnalysisType type, int periodDays) {
    return read(type.toolName(), scope, type, periodDays, false);
}
~~~

`validateToolScope` must map each concrete Tool to one `RoleAgentType`, reject a mismatched analysis type, and reject non-admin scopes with missing school/coach IDs. `COACH_THEORY_STATS` and `COACH_THEORY_WEAKNESS` both return `theoryPractice` with subject one and subject four rows; the weakness Tool filters to the configured weakness threshold. `SCHOOL_COACH_REVIEWS` returns `coachReviews`, `SCHOOL_STUDENT_THEORY` returns `theoryPractice`, enrollment Tools return `aggregates`, and admin Tools return aggregate-only bundles. Legacy `COACH_FACTS`, `SCHOOL_FACTS` and `ADMIN_FACTS` continue to dispatch through the old methods until all callers migrate. Admin readers reject organization IDs. Missing detailed practice data becomes a caveat, never a fabricated count.

- [x] **Step 6: Run fact tests**

~~~powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=RoleAgentFactReaderTest,RoleAgentScopeSqlContractTest,RoleAgentBusinessToolTest,RoleAgentFactContractTest' test
~~~

Expected: PASS for Scope predicates, subjects one/four, reviews, enrollment, onboarding, limits and sensitive-field exclusion.

## Task 3: Implement Executor, Replanner and Tool Adapters

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/executor/RoleAgentExecutor.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/replanner/RoleAgentReplanner.java`
- Create: the eleven concrete Tool adapters listed in File Map
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentTool.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentToolRegistry.java`
- Create: executor, replanner and Tool tests under `springboot/src/test/java/com/jiakao/ydt/agent/role/`

- [x] **Step 1: Write failing execution tests**

Verify order, max calls, deadline, failed/empty results, permission failure and one retry:

~~~java
RoleAgentExecutor.ExecutionResult result = executor.execute(
        plan, context, deadlineNanos, 3);
assertThat(result.toolNames()).containsExactly(
        "SCHOOL_COACH_REVIEWS", "SCHOOL_STUDENT_THEORY",
        "SCHOOL_ENROLLMENT_FUNNEL");
assertThat(result.failedTools()).contains("SCHOOL_STUDENT_THEORY");
RoleAgentPlan retry = replanner.replan(plan, result).orElseThrow();
assertThat(retry.steps()).allMatch(step -> Boolean.TRUE.equals(step.input().get("retry")));
assertThat(replanner.replan(retry, result)).isEmpty();
assertThat(result.outcomes()).extracting(RoleAgentExecutor.ToolOutcome::status)
        .contains(RoleAgentExecutor.ToolStatus.SUCCEEDED_EMPTY, RoleAgentExecutor.ToolStatus.FAILED);
assertThat(replanner.replan(plan, forbiddenResult())).isEmpty();
~~~

- [x] **Step 2: Run the RED test**

~~~powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=RoleAgentExecutorTest,RoleAgentReplannerTest' test
~~~

Expected: compilation fails because executor and replanner are absent.

- [x] **Step 3: Implement the sequential executor**

Use `RoleAgentToolContext` for server-owned Scope, type, period and retry. The public executor contract is:

~~~java
ExecutionResult execute(
        RoleAgentPlan plan,
        RoleAgentToolContext baseContext,
        long deadlineNanos,
        int maxToolCalls)
~~~

Also expose `ExecutionResult execute(RoleAgentPlan plan, RoleAgentToolContext baseContext, long deadlineNanos)` as a test convenience that delegates to the four-argument method with `plan.steps().size()`. `RoleAgentRuntime` must always call the four-argument method with `properties.getMaxToolCalls()` so the configured call limit remains effective.

Before every invocation check both the absolute deadline and the remaining call budget. For each step create `baseContext.forRetry(step.retry())`, so only a replan step carries `retry=true`; do not pass the step input map to SQL. Record redacted `AiAgentToolTrace` values and use these statuses:

~~~java
public static enum ToolStatus { SUCCEEDED, SUCCEEDED_EMPTY, FORBIDDEN, FAILED, TIMEOUT }

public static record ToolOutcome(String toolName, ToolStatus status) {}

public static record ExecutionResult(
        RoleAgentPlan plan,
        List<RoleAgentFactBundle> facts,
        List<AiAgentToolTrace> traces,
        List<ToolOutcome> outcomes,
        int toolCallCount) {
    List<String> toolNames() { return plan.steps().stream().map(RoleAgentStep::toolName).toList(); }
    List<String> failedTools() { return outcomes.stream()
            .filter(item -> item.status() == ToolStatus.FAILED
                    || item.status() == ToolStatus.SUCCEEDED_EMPTY
                    || item.status() == ToolStatus.TIMEOUT)
            .map(ToolOutcome::toolName).toList(); }
}
~~~

`null` and `RoleAgentFactBundle.isEmpty()` produce `SUCCEEDED_EMPTY`. A `BusinessException` with code 403 or the registry's typed access-denied exception produces `FORBIDDEN` and is never added to the retry set. Provider/mapper exceptions produce `FAILED`; an expired boundary produces `TIMEOUT`. All error messages in traces are fixed redacted labels such as `事实读取失败` or `执行时间不足`.

~~~java
public ExecutionResult execute(RoleAgentPlan plan,
        RoleAgentToolContext baseContext, long deadlineNanos, int maxToolCalls) {
    List<RoleAgentFactBundle> facts = new ArrayList<>();
    List<AiAgentToolTrace> traces = new ArrayList<>();
    List<ToolOutcome> outcomes = new ArrayList<>();
    int calls = 0;
    for (int index = 0; index < plan.steps().size(); index++) {
        RoleAgentStep step = plan.steps().get(index);
        if (calls >= maxToolCalls || System.nanoTime() >= deadlineNanos) {
            for (int rest = index; rest < plan.steps().size(); rest++) {
                RoleAgentStep pending = plan.steps().get(rest);
                outcomes.add(new ToolOutcome(pending.toolName(), ToolStatus.TIMEOUT));
                traces.add(new AiAgentToolTrace(pending.toolName(), "TIMEOUT", "执行时间不足"));
            }
            break;
        }
        calls++;
        try {
            RoleAgentToolContext context = baseContext.forRetry(step.retry());
            RoleAgentFactBundle value = registry.execute(step.toolName(), context);
            if (value != null) facts.add(value);
            ToolStatus status = value == null || value.isEmpty()
                    ? ToolStatus.SUCCEEDED_EMPTY : ToolStatus.SUCCEEDED;
            outcomes.add(new ToolOutcome(step.toolName(), status));
            traces.add(new AiAgentToolTrace(step.toolName(), status.name(), null));
        } catch (BusinessException error) {
            ToolStatus status = error.getCode() == 403 ? ToolStatus.FORBIDDEN : ToolStatus.FAILED;
            outcomes.add(new ToolOutcome(step.toolName(), status));
            traces.add(new AiAgentToolTrace(step.toolName(), status.name(),
                    status == ToolStatus.FORBIDDEN ? "当前角色不允许该 Tool" : "事实读取失败"));
        } catch (RuntimeException error) {
            outcomes.add(new ToolOutcome(step.toolName(), ToolStatus.FAILED));
            traces.add(new AiAgentToolTrace(step.toolName(), "FAILED", "事实读取失败"));
        }
    }
    return new ExecutionResult(plan, facts, traces, outcomes, calls);
}
~~~

- [x] **Step 4: Implement one-round Replanner**

Define the exact signature `Optional<RoleAgentPlan> replan(RoleAgentPlan plan, RoleAgentExecutor.ExecutionResult result)`. Match outcomes to steps by their original index. Return empty when `plan.replanningRound() >= 1`, no outcome is `FAILED`, `SUCCEEDED_EMPTY` or `TIMEOUT`, or any failed candidate is `FORBIDDEN`. Otherwise include only the steps whose outcome is retryable, rebuild them with `Map.of("periodDays", plan.periodDays(), "retry", true)`, preserve their original order and preserve role/type/period while incrementing the round. Never add Tools, change names or widen Scope. `RoleAgentReplannerTest` must cover a successful step omitted from the retry plan, a forbidden result with no retry, and the second-round limit.

- [x] **Step 5: Add the eleven concrete adapters and registry entries**

Each adapter owns one fixed name and role and delegates to `RoleAgentFactReader.read`. Create and register exactly these eleven adapters: `COACH_THEORY_STATS`, `COACH_THEORY_WEAKNESS`, `COACH_READINESS`, `SCHOOL_COACH_REVIEWS`, `SCHOOL_STUDENT_THEORY`, `SCHOOL_ENROLLMENT_FUNNEL`, `SCHOOL_COACH_LOAD`, `ADMIN_ONBOARDING`, `ADMIN_ENROLLMENT`, `ADMIN_DATA_QUALITY` and `ADMIN_AI_GOVERNANCE`. Register all adapters explicitly. Do not add model-selected method invocation or an external MCP client.

Change owner/context mismatches in `RoleAgentToolRegistry` to `new BusinessException(403, "当前角色不允许该 Tool")`; keep unknown names, malformed inputs and duplicate registrations as 400-level business errors. This gives the Executor a stable distinction between `FORBIDDEN` and retryable data failures.

~~~java
@Component
public final class SchoolCoachReviewTool implements RoleAgentTool {
    public static final String NAME = "SCHOOL_COACH_REVIEWS";
    private final RoleAgentFactReader reader;
    @Override public String name() { return NAME; }
    @Override public RoleAgentType owner() { return RoleAgentType.SCHOOL_OPERATION; }
    @Override public RoleAgentFactBundle execute(RoleAgentToolContext context) {
        return reader.read(NAME, context.scope(), context.analysisType(),
                context.periodDays(), context.retry());
    }
}
~~~

- [x] **Step 6: Run execution tests**

~~~powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=RoleAgentExecutorTest,RoleAgentReplannerTest,RoleAgentToolRegistryTest,RoleAgentBusinessToolTest' test
~~~

Expected: PASS.

## Task 4: Integrate Multi-Tool Runtime and Fact-Based Results

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentRuntime.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentResultAssembler.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentSituationAssembler.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentRuntimeTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentResultAssemblerTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentSituationAssemblerTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentSecurityAcceptanceTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentEndpointSecurityTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentTestFixtures.java`

- [x] **Step 1: Write the failing runtime test**

Use the exact shared fixture class defined below. Mock a school plan with three Tools and assert all facts reach the assembler and the persisted trace includes all outcomes:

~~~java
RoleAgentPlan schoolPlan = RoleAgentTestFixtures.plan(
        "SCHOOL_COACH_REVIEWS", "SCHOOL_STUDENT_THEORY", "SCHOOL_ENROLLMENT_FUNNEL");
properties.setMaxToolCalls(3);
RoleAgentFactBundle schoolFacts = RoleAgentTestFixtures.schoolFacts();
RoleAgentAnalysisResponse assembled = RoleAgentTestFixtures.response("教练评价与报名学员理论情况已整理");
when(planner.plan(RoleAgentType.SCHOOL_OPERATION,
        RoleAgentAnalysisType.OPERATIONS_PULSE, 30)).thenReturn(schoolPlan);
when(executor.execute(any(), any(), anyLong(), eq(3)))
        .thenReturn(RoleAgentTestFixtures.execution(schoolPlan, schoolFacts));
when(resultAssembler.merge(eq(RoleAgentAnalysisType.OPERATIONS_PULSE), anyList()))
        .thenReturn(schoolFacts);
when(resultAssembler.assemble(anyLong(), any(), eq(RoleAgentAnalysisType.OPERATIONS_PULSE),
        eq(schoolFacts), any())).thenReturn(assembled);
when(narrativeService.enrich(any(), eq(assembled), eq(schoolFacts), any(Duration.class)))
        .thenReturn(assembled);
when(narrativeService.enrich(any(), eq(assembled), eq(schoolFacts), any(Duration.class), any()))
        .thenReturn(assembled);
RoleAgentAnalysisResponse response = runtime.analyze(
        user, RoleAgentTestFixtures.request("OPERATIONS_PULSE", 30, null));
verify(resultAssembler).assemble(anyLong(), any(),
        eq(RoleAgentAnalysisType.OPERATIONS_PULSE),
        argThat(facts -> facts.coachReviews().size() == 1
                && facts.theoryPractice().size() == 2), any());
verify(runService).complete(any(), anyLong(), eq(assembled),
        argThat(trace -> trace.size() == 3
                && trace.stream().map(AiAgentToolTrace::tool).toList()
                .equals(List.of("SCHOOL_COACH_REVIEWS", "SCHOOL_STUDENT_THEORY",
                        "SCHOOL_ENROLLMENT_FUNNEL"))), anyBoolean(), anyString());
assertThat(response.summary()).contains("教练评价");
~~~

`RoleAgentTestFixtures` is a real test source file, not an implicit helper. It must expose these exact methods and values so every later snippet compiles:

~~~java
public final class RoleAgentTestFixtures {
    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 9, 8, 10, 0);

    private RoleAgentTestFixtures() {}

    public static RoleAgentPlan plan(String... toolNames) {
        return new RoleAgentPlan(RoleAgentType.SCHOOL_OPERATION,
                RoleAgentAnalysisType.OPERATIONS_PULSE, 30,
                Arrays.stream(toolNames)
                        .map(name -> new RoleAgentStep(name,
                                Map.of("periodDays", 30, "retry", false)))
                        .toList(), 0);
    }

    public static RoleAgentAnalysisRequest request(String analysisType, int periodDays, String focus) {
        return new RoleAgentAnalysisRequest(analysisType, periodDays, focus);
    }

    public static RoleAgentFactBundle schoolFacts() {
        return new RoleAgentFactBundle(RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(), List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 1, 6, new BigDecimal("82.5"), 86,
                        new BigDecimal("83.3"), 3, AS_OF, AS_OF),
                        new RoleAgentFactRows.TheoryPracticeRow(
                                "学员甲", 4, 4, new BigDecimal("78.0"), 80,
                                new BigDecimal("75.0"), 2, AS_OF, AS_OF)),
                List.of(new RoleAgentFactRows.CoachReviewRow(
                        "教练甲", 12, new BigDecimal("4.6"), new BigDecimal("4.7"), AS_OF)),
                List.of(), AS_OF);
    }

    public static RoleAgentExecutor.ExecutionResult execution(
            RoleAgentPlan plan, RoleAgentFactBundle facts) {
        return new RoleAgentExecutor.ExecutionResult(plan, List.of(facts),
                plan.steps().stream()
                        .map(step -> new AiAgentToolTrace(step.toolName(), "SUCCEEDED", null))
                        .toList(),
                plan.steps().stream()
                        .map(step -> new RoleAgentExecutor.ToolOutcome(
                                step.toolName(), RoleAgentExecutor.ToolStatus.SUCCEEDED))
                        .toList(), plan.steps().size());
    }

    public static RoleAgentAnalysisResponse response(String summary) {
        return new RoleAgentAnalysisResponse(99L, "SCHOOL_OPERATION", "OPERATIONS_PULSE",
                "ANALYZED", false, "本驾校运营数据", AS_OF, summary,
                List.of(), List.of(), List.of(), List.of(),
                List.of(new AiAgentToolTrace("SCHOOL_COACH_REVIEWS", "SUCCEEDED", null),
                        new AiAgentToolTrace("SCHOOL_STUDENT_THEORY", "SUCCEEDED", null),
                        new AiAgentToolTrace("SCHOOL_ENROLLMENT_FUNNEL", "SUCCEEDED", null)),
                null);
    }
}
~~~

Add these two methods to the same fixture class so Task 5 has concrete data rather than an implicit helper:

~~~java
public static RoleAgentFactBundle coachFacts() {
    return new RoleAgentFactBundle(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
            List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                    "学员甲", 2, null, null, "SUBJECT1", 55, "PENDING", true, AS_OF)),
            List.of(), List.of(),
            List.of(new RoleAgentFactRows.TheoryPracticeRow(
                    "学员甲", 1, 6, new BigDecimal("58.0"), 55,
                    new BigDecimal("50.0"), 5, AS_OF, AS_OF),
                    new RoleAgentFactRows.TheoryPracticeRow(
                            "学员甲", 4, 3, new BigDecimal("76.0"), 76,
                            new BigDecimal("66.7"), 1, AS_OF, AS_OF)),
            List.of(), List.of("科目数据来自模拟考试和错题本，不能代表全部刷题记录"), AS_OF);
}

public static RoleAgentFactBundle adminFacts() {
    return new RoleAgentFactBundle(RoleAgentAnalysisType.PLATFORM_PULSE,
            List.of(), List.of(),
            List.of(new RoleAgentFactRows.AggregateRow("school_onboarding", "ACTIVE", 8, AS_OF),
                    new RoleAgentFactRows.AggregateRow("coach_onboarding", "ACTIVE", 24, AS_OF),
                    new RoleAgentFactRows.AggregateRow("student_enrollment", "ACTIVE", 320, AS_OF)),
            List.of(), List.of(), List.of(), AS_OF);
}
~~~

The fixture imports `Arrays`, `BigDecimal`, `LocalDateTime`, `List`, `Map`, `AiAgentToolTrace`, `RoleAgentAnalysisRequest`, `RoleAgentAnalysisResponse`, `RoleAgentAnalysisType`, `RoleAgentFactBundle`, `RoleAgentFactRows`, `RoleAgentPlan`, `RoleAgentStep`, `RoleAgentType` and `RoleAgentExecutor`. `RoleAgentBusinessToolTest` must use the same fixture rows when asserting subject and sensitive-field boundaries.

- [x] **Step 2: Run the RED test**

~~~powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=RoleAgentRuntimeTest,RoleAgentResultAssemblerTest' test
~~~

Expected: assertion or compilation failure because Runtime still invokes one fact Tool.

- [x] **Step 3: Execute one plan under one deadline**

After current identity, feature and Scope checks, execute the plan and at most one retry under the existing server deadline:

~~~java
RoleAgentPlan plan = planner.plan(profile.agentType(), analysis, periodDays);
RoleAgentExecutor.ExecutionResult first = awaitWithinDeadline(
        () -> executor.execute(plan, context, deadlineNanos, properties.getMaxToolCalls()),
        deadlineNanos);
List<RoleAgentFactBundle> bundles = new ArrayList<>(first.facts());
List<AiAgentToolTrace> trace = new ArrayList<>(first.traces());
Optional<RoleAgentPlan> retry = replanner.replan(plan, first);
if (retry.isPresent() && System.nanoTime() < deadlineNanos) {
    RoleAgentExecutor.ExecutionResult second = awaitWithinDeadline(
            () -> executor.execute(retry.get(), context, deadlineNanos, properties.getMaxToolCalls()),
            deadlineNanos);
    bundles.addAll(second.facts());
    trace.addAll(second.traces());
}
RoleAgentFactBundle facts = resultAssembler.merge(analysis, bundles);
RoleAgentAnalysisResponse base = resultAssembler.assemble(
        runId, scope, analysis, facts, List.copyOf(trace));
~~~

Add `RoleAgentPlanner planner`, `RoleAgentExecutor executor` and `RoleAgentReplanner replanner` to the Runtime constructor. Its fixed constructor signature is:

~~~java
RoleAgentRuntime(
        AiAgentProperties properties,
        RoleAgentProfileRegistry profileRegistry,
        AgentScopeResolver scopeResolver,
        RoleAgentPlanner planner,
        RoleAgentExecutor executor,
        RoleAgentReplanner replanner,
        RoleAgentResultAssembler resultAssembler,
        RoleAgentNarrativeService narrativeService,
        AiAgentRunService runService,
        RoleAgentExecutionBoundary executionBoundary)
~~~

Update `RoleAgentRuntimeTest`, `RoleAgentEndpointSecurityTest` and `RoleAgentSecurityAcceptanceTest` to inject the new dependencies. Do not keep a hidden single-Tool fallback constructor: every Runtime path must use the server-created plan, and the existing tests must verify all Tool traces are persisted. Do not replan a second time. If all facts are empty, preserve current `NO_DATA` or bounded Tool failure behavior.

- [x] **Step 4: Merge one fact snapshot and run tests**

Expose the exact merge contract `public RoleAgentFactBundle merge(RoleAgentAnalysisType type, List<RoleAgentFactBundle> bundles)`. It must reject a null type, reject a bundle with another analysis type, flatten all non-null bundles, deduplicate theory rows by `(displayName, subject)`, review rows by `(displayName, dataAsOf)`, and preserve the latest non-null `dataAsOf`, distinct caveats, the eight-field bundle limits, and aggregate-only admin data. `RoleAgentResultAssemblerTest` must assert a retry does not double-count the same subject row.

`RoleAgentSituationAssembler` must consume the new fields instead of silently ignoring them: include subject-one/subject-four practice coverage and weak latest score/pass-rate/wrong-question signals in coach and school signals; include recent coach-rating coverage in school signals; keep admin output aggregate-only. Use explicit thresholds in tests: latest score `< 60` or pass rate `< 60` is `HIGH`, latest score `60..79` or any wrong-question count is `MEDIUM`, and coach recent average `< 4.0` is `MEDIUM`. Empty new lists must not create invented zeroes. `RoleAgentSituationAssemblerTest` must cover these thresholds and prove admin data cannot expose person rows.

~~~powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=RoleAgentRuntimeTest,RoleAgentResultAssemblerTest,RoleAgentSituationAssemblerTest,RoleAgentSecurityAcceptanceTest' test
~~~

Expected: PASS.

## Task 5: Add Deterministic and Model-Enhanced Oral Summaries

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeTemplates.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeVerifier.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeServiceTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentResultAssemblerTest.java`

- [x] **Step 1: Write failing summary tests**

~~~java
assertThat(templates.summary(RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
        RoleAgentTestFixtures.coachFacts())).contains("名学员", "科目一", "科目四");
assertThat(templates.summary(RoleAgentAnalysisType.OPERATIONS_PULSE,
        RoleAgentTestFixtures.schoolFacts())).contains("教练评价", "报名学员");
assertThat(templates.summary(RoleAgentAnalysisType.PLATFORM_PULSE,
        RoleAgentTestFixtures.adminFacts())).contains("驾校", "教练", "学员")
        .doesNotContain("studentId", "手机号");
~~~

Add a test for each role expecting a deterministic summary even when no model is available. Add a timeout/provider-error test expecting that summary with `degraded=true` and caveat `模型摘要暂不可用`, and a verifier test where model text changes a number or adds “审批/通知”; keep the deterministic summary unchanged.

- [x] **Step 2: Run the RED test**

~~~powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=RoleAgentNarrativeServiceTest,RoleAgentResultAssemblerTest' test
~~~

Expected: failure because the current narrative service enriches only knowledge-backed analyses.

- [x] **Step 3: Implement fact-first templates**

Create `RoleAgentNarrativeTemplates.summary(type, facts)` with no database access:

~~~java
public String summary(RoleAgentAnalysisType type, RoleAgentFactBundle facts) {
    return switch (type.roleAgentType()) {
        case COACH_TEACHING -> coachSummary(facts);
        case SCHOOL_OPERATION -> schoolSummary(facts);
        case ADMIN_GOVERNANCE -> adminSummary(facts);
    };
}
~~~

Coach text mentions how many students have subject-one and subject-four mock-exam evidence, the weak score/wrong-question caveat and an evidence-based follow-up. School text mentions coach ratings, enrolled-student subject-one/subject-four theory coverage and enrollment status. Admin text mentions school, coach and student onboarding/enrollment aggregate status only. Empty metrics say “暂无可用统计”, never invented zeroes. `RoleAgentNarrativeService.enrich` must first replace the assembler's generic summary with this template; if the fact bundle is empty, return that deterministic empty summary without a model call. For non-empty facts, use the template as the only fallback for all three roles.

- [x] **Step 4: Enable optional model enhancement with validation**

Build a bounded trusted-facts prompt containing every typed fact (including theory practice and coach reviews), coverage, `dataAsOf` and caveats. Call the existing trusted-facts chat method for all three roles only while the role deadline has time; call public RAG only when `analysisType.usesKnowledge()` is true, and pass an empty RAG context for school/admin analyses. Set a canonical server-generated `UUID` turn id on the internal `AiChatRequest` so the later AI request contract is satisfied. Require short spoken Chinese, exact numbers, no identifiers and no write actions. On deadline exhaustion, provider error, malformed output, changed number, new name or prohibited action, return the deterministic template with `degraded=true` and one bounded caveat; do not throw the optional model timeout to the Runtime. Never replace situation, priorities or Scope. Update `RoleAgentNarrativeService` constructors to inject `RoleAgentNarrativeTemplates` while retaining the existing test construction overloads.

`RoleAgentNarrativeVerifier` must expose `verifiedOrFallback(candidate, allowedTokens, fallback)` and reject unknown names, changed numeric tokens, phone/contact/credential literals, and write words including “审批”“通知”“预约”“提交”“分配”“发送”. Extend its vocabulary builder to include the two new typed fact lists and test all three roles.

- [x] **Step 5: Run narrative tests**

~~~powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=RoleAgentNarrativeServiceTest,RoleAgentNarrativeVerifierTest,RoleAgentResultAssemblerTest' test
~~~

Expected: PASS for all three roles, model success, timeout fallback, number preservation, redaction and prohibited-action rejection.

## Task 6: Present Conclusions First

**Files:**
- Modify: `vue/src/components/ai/RoleAgentResult.vue`
- Modify: `vue/src/components/ai/RoleAgentResult.test.js`

- [x] **Step 1: Write failing component assertions**

Use a fixture with a conversational summary, actions, coverage caveat and Tool trace. Assert summary before priorities, actions in plain language and Tool details closed by default. Keep a legacy fixture without new fields.

- [x] **Step 2: Implement the result presentation**

Keep the current status section. Present `summary` as the primary conclusion and render recommendations under “建议你先做”. Keep Tool names, statuses and source metadata collapsed. Do not render IDs, query parameters, prompts or raw JSON. Preserve `NO_DATA`, `PARTIAL` and legacy fallbacks.

- [x] **Step 3: Run component tests**

~~~powershell
Set-Location 'C:\Users\ASUS\IdeaProjects\DrivingTest\vue'
npm test -- --run src/components/ai/RoleAgentResult.test.js
~~~

Expected: PASS.

## Task 7: Validate Role Agent End to End

- [x] **Step 1: Run all role backend tests**

~~~powershell
Set-Location 'C:\Users\ASUS\IdeaProjects\DrivingTest\springboot'
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=RoleAgentContractTest,RoleAgentEndpointSecurityTest,RoleAgentRequestParserTest,RoleAgentProfileRegistryTest,RoleAgentSecurityAcceptanceTest,RoleAgentPlannerTest,RoleAgentExecutorTest,RoleAgentReplannerTest,RoleAgentFactContractTest,RoleAgentFactReaderTest,RoleAgentScopeSqlContractTest,RoleAgentBusinessToolTest,RoleAgentToolRegistryTest,RoleAgentRuntimeTest,RoleAgentResultAssemblerTest,RoleAgentSituationAssemblerTest,RoleAgentNarrativeServiceTest,RoleAgentNarrativeVerifierTest' test
~~~

Expected: BUILD SUCCESS.

- [x] **Step 2: Run frontend role tests and build**

~~~powershell
Set-Location 'C:\Users\ASUS\IdeaProjects\DrivingTest\vue'
npm test -- --run src/components/ai/RoleAgentResult.test.js src/views/ai/RoleAgentWorkspacePage.test.js
npm run build
~~~

Expected: selected tests pass and production build succeeds.

- [ ] **Step 3: Perform real-scope acceptance**

Using current MySQL data and real accounts, verify coach results contain only own students' subject-one/subject-four mock and wrong-book aggregates; school results contain only own coach reviews, enrolled-student theory and enrollment status; admin results contain onboarding aggregates with no person rows; empty ranges explain coverage; one failed Tool creates at most one retry; and model timeout returns an oral deterministic summary.

- [ ] **Step 4: Review and commit explicit paths**

> Verification note: role-focused backend tests passed (including SQL/fact/narrative/runtime security contracts), MySQL integration tests were skipped because `ROLE_AGENT_IT_JDBC_URL`, `ROLE_AGENT_IT_USERNAME`, and `ROLE_AGENT_IT_PASSWORD` are unset, and frontend role tests/build passed. Real role-account scope acceptance, real DashScope model acceptance, and commit were not performed.

~~~powershell
Set-Location 'C:\Users\ASUS\IdeaProjects\DrivingTest'
$rolePlanPath = 'docs/superpowers/plans/2026-09-08-role-agent-business-analysis.md'
$rolePlanText = Get-Content -Raw $rolePlanPath
$roleMapText = $rolePlanText.Substring(0, $rolePlanText.IndexOf('## Task'))
$roleFiles = [regex]::Matches($roleMapText, '(?m)^- (?:Create|Modify): `([^`]+)`') |
    ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique
git diff -- $roleFiles
git status --short -- $roleFiles
git add -- $roleFiles
git diff --cached --name-only
git commit -m "feat: add scoped role agent business analysis"
~~~

Expected: only intended role-agent files are staged.

## MCP Boundary

No external MCP client is enabled by this plan. Local database facts remain explicit Service/Mapper Tools. A future external provider requires a real endpoint, credential, timeout, source label and Scope contract; it cannot be fake data or a way to bypass authorization.

package com.jiakao.ydt.agent.role;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentCoverage;
import com.jiakao.ydt.agent.role.model.RoleAgentPriority;
import com.jiakao.ydt.agent.role.model.RoleAgentPublicFacts;
import com.jiakao.ydt.agent.role.model.RoleAgentRecommendation;
import com.jiakao.ydt.agent.role.model.RoleAgentSituation;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.service.RoleAgentRuntime;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;

class RoleAgentContractTest {

    @Test
    void mapsSecurityRolesToStableAgentTypes() {
        assertThat(RoleAgentType.forRole("COACH").agentType()).isEqualTo("COACH_TEACHING");
        assertThat(RoleAgentType.forRole("SCHOOL").agentType()).isEqualTo("SCHOOL_OPERATION");
        assertThat(RoleAgentType.forRole("ADMIN").agentType()).isEqualTo("ADMIN_GOVERNANCE");
    }

    @Test
    void exposesAnalysesInTheirStableRoleSpecificOrder() {
        assertThat(RoleAgentAnalysisType.forAgent(RoleAgentType.COACH_TEACHING))
                .containsExactly(
                        RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                        RoleAgentAnalysisType.TEACHING_PLAN,
                        RoleAgentAnalysisType.EXAM_READINESS);
        assertThat(RoleAgentAnalysisType.forAgent(RoleAgentType.SCHOOL_OPERATION))
                .containsExactly(
                        RoleAgentAnalysisType.OPERATIONS_PULSE,
                        RoleAgentAnalysisType.COACH_LOAD_REVIEW,
                        RoleAgentAnalysisType.STUDENT_PROGRESS_RISK);
        assertThat(RoleAgentAnalysisType.forAgent(RoleAgentType.ADMIN_GOVERNANCE))
                .containsExactly(
                        RoleAgentAnalysisType.PLATFORM_PULSE,
                        RoleAgentAnalysisType.DATA_QUALITY_REVIEW,
                        RoleAgentAnalysisType.AI_GOVERNANCE_REVIEW);

        assertThat(RoleAgentAnalysisType.values())
                .extracting(
                        RoleAgentAnalysisType::title,
                        RoleAgentAnalysisType::defaultPeriodDays,
                        RoleAgentAnalysisType::toolName,
                        RoleAgentAnalysisType::usesKnowledge)
                .containsExactly(
                        tuple("学员风险盘点", 365, "COACH_FACTS", false),
                        tuple("近期教学计划", 365, "COACH_FACTS", false),
                        tuple("考试准备度", 365, "COACH_FACTS", true),
                        tuple("运营健康盘点", 365, "SCHOOL_FACTS", false),
                        tuple("教练负载分析", 365, "SCHOOL_FACTS", false),
                        tuple("学员进度风险", 365, "SCHOOL_FACTS", false),
                        tuple("平台运营总览", 365, "ADMIN_FACTS", false),
                        tuple("数据质量检查", 365, "ADMIN_FACTS", false),
                        tuple("AI治理检查", 365, "ADMIN_FACTS", false));
    }

    @Test
    void roleAgentFlagsAreNestedDefaultOffAndDoNotChangeStudentSettings() {
        AiAgentProperties properties = new AiAgentProperties();

        assertThat(properties.isEnabled()).isFalse();
        assertThat(properties.getMaxToolCalls()).isEqualTo(6);
        assertThat(properties.getMaxReplans()).isEqualTo(1);
        assertThat(properties.getMaxExecutionMillis()).isEqualTo(15000);
        AiAgentProperties.RoleAgents roleAgents = properties.getRoleAgents();
        assertThat(roleAgents.isEnabled()).isFalse();
        assertThat(roleAgents.isCoachEnabled()).isFalse();
        assertThat(roleAgents.isSchoolEnabled()).isFalse();
        assertThat(roleAgents.isAdminEnabled()).isFalse();

        roleAgents.setCoachEnabled(true);
        roleAgents.setSchoolEnabled(true);
        roleAgents.setAdminEnabled(true);
        assertThat(roleAgents.enabledFor(RoleAgentType.COACH_TEACHING)).isFalse();
        assertThat(roleAgents.enabledFor(RoleAgentType.SCHOOL_OPERATION)).isFalse();
        assertThat(roleAgents.enabledFor(RoleAgentType.ADMIN_GOVERNANCE)).isFalse();

        roleAgents.setEnabled(true);
        assertThat(roleAgents.enabledFor(RoleAgentType.COACH_TEACHING)).isTrue();
        assertThat(roleAgents.enabledFor(RoleAgentType.SCHOOL_OPERATION)).isTrue();
        assertThat(roleAgents.enabledFor(RoleAgentType.ADMIN_GOVERNANCE)).isTrue();
    }

    @Test
    void publicStudentRequestFormatIsUnchangedAndCarriesNoIdentityOrToolFields() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        JsonNode requestJson = objectMapper.valueToTree(
                new DrivingAgentRequest(1, 30, "提升理论考试通过率", 3));

        assertThat(requestJson.fieldNames()).toIterable().containsExactly(
                "subject", "windowDays", "goal", "topK");
    }

    @Test
    void publicRoleCatalogNeverContainsTheStudentInternalGoal() {
        // 学生内部目标 STUDY_PLAN 不属于统一角色分析目录：三张角色卡的分析类型集合里没有它，
        // STUDENT_DRIVING 也不是可公开的角色 Agent 类型。
        assertThat(RoleAgentAnalysisType.values())
                .extracting(Enum::name)
                .doesNotContain(AgentGraphExecutionService.STUDENT_GOAL)
                .doesNotContain("STUDY_PLAN");
        assertThat(RoleAgentType.values())
                .extracting(RoleAgentType::agentType)
                .containsExactly("COACH_TEACHING", "SCHOOL_OPERATION", "ADMIN_GOVERNANCE")
                .doesNotContain(AgentGraphExecutionService.STUDENT_AGENT_TYPE);
        for (RoleAgentType type : RoleAgentType.values()) {
            assertThat(RoleAgentAnalysisType.forAgent(type))
                    .extracting(Enum::name)
                    .doesNotContain(AgentGraphExecutionService.STUDENT_GOAL);
        }
    }

    @Test
    void asyncRoleEntranceRejectsTheStudentInternalGoal() {
        RoleAgentRuntime runtime = new RoleAgentRuntime(
                new RoleAgentProfileRegistry(), mock(AgentGraphExecutionService.class));

        // 学生内部目标既不是角色分析任务，也不是教练卡允许的任务。
        assertThatThrownBy(() -> runtime.graphRequestFor(
                new SecurityUser(7L, "coach", "", "COACH", 11L, true),
                new RoleAgentAnalysisRequest(AgentGraphExecutionService.STUDENT_GOAL, 30, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("当前角色不允许该分析任务");
    }

    @Test
    void responseSerializationContainsOnlyThePublicRoleAnalysisContract() throws Exception {
        LocalDateTime generatedAt = LocalDateTime.of(2026, 8, 17, 12, 0);
        RoleAgentAnalysisRequest request = new RoleAgentAnalysisRequest("EXAM_READINESS", 30, "科目一");
        RoleAgentPriority priority = new RoleAgentPriority(
                "待考学员", "HIGH", List.of("近三次成绩波动"), generatedAt, "安排专项复习");
        RoleAgentRecommendation recommendation = new RoleAgentRecommendation("HIGH", "本周完成专项复习");
        RoleAgentAnalysisResponse response = new RoleAgentAnalysisResponse(
                91L,
                "COACH_TEACHING",
                request.analysisType(),
                "ANALYZED",
                false,
                "当前教练负责范围",
                generatedAt,
                "1 名学员需要关注",
                List.of(priority),
                List.of(recommendation),
                List.of(),
                List.of(new AiSource("question:1", 1L, 1, "交通标志", 0.91f)),
                List.of(new AiAgentToolTrace("COACH_FACTS", "SUCCEEDED", null)),
                new RoleAgentSituation("ATTENTION", "当前教学状态需要跟进", "存在待跟进事实",
                        List.of("1 项中优先级事项"), List.of("人工核对相关事实")));

        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        JsonNode requestJson = objectMapper.valueToTree(request);
        JsonNode priorityJson = objectMapper.valueToTree(priority);
        JsonNode recommendationJson = objectMapper.valueToTree(recommendation);
        JsonNode responseJson = objectMapper.valueToTree(response);

        assertThat(requestJson.fieldNames()).toIterable().containsExactly(
                "analysisType", "periodDays", "focus");
        assertThat(priorityJson.fieldNames()).toIterable().containsExactly(
                "displayName", "priority", "evidence", "dataAsOf", "recommendation");
        assertThat(recommendationJson.fieldNames()).toIterable().containsExactly(
                "priority", "text");
        assertThat(responseJson.fieldNames()).toIterable().containsExactly(
                "runId", "agentType", "analysisType", "resultState", "degraded", "scopeLabel",
                "generatedAt", "summary", "priorities", "recommendations", "actions", "dataCaveats", "sources", "steps",
                "situation", "facts", "coverage", "warnings", "delivery", "orchestration", "dashboard");
        assertThat(responseJson.path("priorities").get(0).fieldNames()).toIterable().containsExactly(
                "displayName", "priority", "evidence", "dataAsOf", "recommendation");
        assertThat(responseJson.path("recommendations").get(0).fieldNames()).toIterable().containsExactly(
                "priority", "text");
        assertThat(responseJson.path("actions").elements()).toIterable().containsExactly(
                responseJson.path("recommendations").get(0).path("text"),
                responseJson.path("situation").path("nextActions").get(0));
        assertThat(responseJson.path("sources").get(0).fieldNames()).toIterable().containsExactly(
                "id", "questionId", "subject", "chapter", "score");
        assertThat(responseJson.path("steps").get(0).fieldNames()).toIterable().containsExactly(
                "tool", "status", "error");
        assertThat(responseJson.path("situation").fieldNames()).toIterable().containsExactly(
                "status", "headline", "detail", "signals", "nextActions");
        assertThat(responseJson.path("facts").fieldNames()).toIterable().containsExactly(
                "studentRisks", "coachLoads", "aggregates", "theoryPractice", "coachReviews");
        assertThat(responseJson.path("coverage").fieldNames()).toIterable().containsExactly(
                "studentRiskRows", "coachLoadRows", "aggregateRows", "theoryPracticeRows",
                "coachReviewRows", "subjectOneRows", "subjectFourRows", "dataAsOf");
        assertThat(responseJson.path("warnings")).isEmpty();

        assertThat(normalizedFieldNames(responseJson)).doesNotContain(
                "userid",
                "studentid",
                "coachid",
                "schoolid",
                "phone",
                "phonenumber",
                "email",
                "emailaddress",
                "identitycard",
                "identitycardnumber",
                "idcard",
                "idcardnumber",
                "contact",
                "credential");
    }

    @Test
    void legacyThirteenParameterConstructionDefaultsNewPublicSectionsToEmptyValues()
            throws Exception {
        RoleAgentAnalysisResponse legacy = new RoleAgentAnalysisResponse(
                92L, "COACH_TEACHING", "STUDENT_RISK_REVIEW", "ANALYZED", false,
                "本人名下且同校的报名学员", null, "旧结果", List.of(), List.of(), List.of(),
                List.of(), List.of());

        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        JsonNode json = objectMapper.valueToTree(legacy);

        assertThat(legacy.situation()).isNull();
        assertThat(legacy.actions()).isEmpty();
        assertThat(legacy.facts().studentRisks()).isEmpty();
        assertThat(legacy.coverage()).isEqualTo(com.jiakao.ydt.agent.role.model.RoleAgentCoverage.empty());
        assertThat(legacy.warnings()).isEmpty();
        // 图编排摘要是纯加性字段：旧构造点拿到 null，行为与新增之前一致。
        assertThat(legacy.orchestration()).isNull();
        assertThat(legacy.delivery()).isEmpty();
        assertThat(json.path("facts").fieldNames()).toIterable().containsExactly(
                "studentRisks", "coachLoads", "aggregates", "theoryPractice", "coachReviews");
        assertThat(json.path("coverage").path("aggregateRows").asInt()).isZero();
        assertThat(json.path("warnings")).isEmpty();
    }

    @Test
    void graphOrchestrationIsAnOptionalAdditiveFieldOnTheSyncResponse() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        AgentOrchestration summary = new AgentOrchestration(
                "coach_teaching_graph", "COACH", 4, 9, 100, 200, 300,
                "teaching_plan_author", "maxRounds", true, "轮次护栏触发");

        RoleAgentAnalysisResponse withSummary = new RoleAgentAnalysisResponse(
                93L, "COACH_TEACHING", "STUDENT_RISK_REVIEW", "PARTIAL", true,
                "本人名下且同校的报名学员", null, "摘要", List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), null,
                RoleAgentPublicFacts.empty(), RoleAgentCoverage.empty(),
                List.of(), "交付物", summary);

        assertThat(withSummary.orchestration()).isSameAs(summary);
        JsonNode json = objectMapper.valueToTree(withSummary);
        assertThat(json.path("orchestration").path("graphId").asText())
                .isEqualTo("coach_teaching_graph");
        assertThat(json.path("orchestration").path("turns").asInt()).isEqualTo(4);
        assertThat(json.path("orchestration").path("guardrailTripped").asText())
                .isEqualTo("maxRounds");
        assertThat(json.path("delivery").asText()).isEqualTo("交付物");
    }

    @Test
    void roleResultsExposeIndependentFactsCoverageAndWarningsWithAdminAggregationOnly()
            throws Exception {
        LocalDateTime asOf = LocalDateTime.of(2026, 9, 8, 10, 0);
        RoleAgentResultAssembler assembler = new RoleAgentResultAssembler();

        RoleAgentFactBundle coachFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        "学员甲", 2, null, null, "SUBJECT1", 55,
                        "PENDING", true, asOf)),
                List.of(), List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 1, 3, java.math.BigDecimal.valueOf(66), 62,
                        java.math.BigDecimal.valueOf(33.3), 2, asOf, asOf)),
                List.of(), List.of("仅覆盖近期可读取的理论记录"), asOf);
        JsonNode coachJson = new ObjectMapper().findAndRegisterModules().valueToTree(
                assembler.assemble(1L,
                        new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 31L,
                                "本人名下且同校的报名学员"),
                        RoleAgentAnalysisType.STUDENT_RISK_REVIEW, coachFacts, List.of()));

        assertThat(coachJson.has("facts")).isTrue();
        assertThat(coachJson.has("coverage")).isTrue();
        assertThat(coachJson.has("warnings")).isTrue();
        assertThat(coachJson.path("facts").path("studentRisks").get(0)
                .path("displayName").asText()).isEqualTo("学员甲");
        assertThat(coachJson.path("coverage").path("studentRiskRows").asInt()).isEqualTo(1);
        assertThat(coachJson.path("coverage").path("subjectOneRows").asInt()).isEqualTo(1);
        assertThat(coachJson.path("warnings").get(0).asText())
                .isEqualTo("仅覆盖近期可读取的理论记录");

        RoleAgentFactBundle schoolFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.OPERATIONS_PULSE,
                List.of(), List.of(), List.of(), List.of(),
                List.of(new RoleAgentFactRows.CoachReviewRow(
                        "教练甲", 4, java.math.BigDecimal.valueOf(4.5),
                        java.math.BigDecimal.valueOf(4.6), asOf)),
                List.of("评价只统计已读取的评价记录"), asOf);
        JsonNode schoolJson = new ObjectMapper().findAndRegisterModules().valueToTree(
                assembler.assemble(2L,
                        new AgentScope(RoleAgentType.SCHOOL_OPERATION, 31L, null,
                                "本驾校教练与报名学员"),
                        RoleAgentAnalysisType.OPERATIONS_PULSE, schoolFacts, List.of()));

        assertThat(schoolJson.path("facts").path("coachReviews").get(0)
                .path("displayName").asText()).isEqualTo("教练甲");
        assertThat(schoolJson.path("coverage").path("coachReviewRows").asInt()).isEqualTo(1);
        assertThat(schoolJson.path("warnings").get(0).asText())
                .isEqualTo("评价只统计已读取的评价记录");

        RoleAgentFactBundle adminFacts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        "学员甲", 2, null, null, "SUBJECT1", 55,
                        "PENDING", true, asOf)),
                List.of(new RoleAgentFactRows.CoachLoadRow(
                        "教练甲", 2, 1, 3, asOf)),
                List.of(new RoleAgentFactRows.AggregateRow(
                        "student_onboarding", "ACTIVE", 8, asOf)),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        "学员甲", 1, 3, java.math.BigDecimal.valueOf(66), 62,
                        java.math.BigDecimal.valueOf(33.3), 2, asOf, asOf)),
                List.of(new RoleAgentFactRows.CoachReviewRow(
                        "教练甲", 4, java.math.BigDecimal.valueOf(4.5),
                        java.math.BigDecimal.valueOf(4.6), asOf)),
                List.of("管理员只应看到聚合结果"), asOf);
        JsonNode adminJson = new ObjectMapper().findAndRegisterModules().valueToTree(
                assembler.assemble(3L,
                        new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, null,
                                "平台聚合数据（不含个人明细）"),
                        RoleAgentAnalysisType.PLATFORM_PULSE, adminFacts, List.of()));

        assertThat(adminJson.path("facts").path("aggregates")).hasSize(1);
        assertThat(adminJson.path("facts").path("studentRisks")).isEmpty();
        assertThat(adminJson.path("facts").path("coachLoads")).isEmpty();
        assertThat(adminJson.path("facts").path("theoryPractice")).isEmpty();
        assertThat(adminJson.path("facts").path("coachReviews")).isEmpty();
        assertThat(adminJson.path("coverage").path("aggregateRows").asInt()).isEqualTo(1);
        assertThat(adminJson.path("coverage").path("studentRiskRows").asInt()).isZero();
        assertThat(normalizedFieldNames(adminJson)).doesNotContain(
                "userid", "studentid", "coachid", "schoolid", "phone", "phonenumber");
        assertThat(adminJson.toString()).doesNotContain("学员甲", "教练甲");
    }

    private Set<String> normalizedFieldNames(JsonNode node) {
        Set<String> fieldNames = new LinkedHashSet<>();
        collectFieldNames(node, fieldNames);
        return fieldNames;
    }

    private void collectFieldNames(JsonNode node, Set<String> fieldNames) {
        if (node.isObject()) {
            node.fields().forEachRemaining(field -> {
                fieldNames.add(normalizeFieldName(field.getKey()));
                collectFieldNames(field.getValue(), fieldNames);
            });
        } else if (node.isArray()) {
            node.elements().forEachRemaining(element -> collectFieldNames(element, fieldNames));
        }
    }

    private String normalizeFieldName(String fieldName) {
        return fieldName.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
    }
}

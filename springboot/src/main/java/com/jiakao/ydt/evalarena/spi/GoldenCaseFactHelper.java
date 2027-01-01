package com.jiakao.ydt.evalarena.spi;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jiakao.ydt.agent.golden.GoldenCase;
import com.jiakao.ydt.agent.graph.l2.StructuredAuthorContract;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.security.RoleAgentRequestParser;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;
import com.jiakao.ydt.common.exception.BusinessException;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 黄金评测用例事实装配、边界门禁与结构化响应生成器（严禁修改 {@code golden/v1/} 夹具）。
 */
final class GoldenCaseFactHelper {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 8, 12, 0);
    private static final RoleAgentRequestParser REQUEST_PARSER = new RoleAgentRequestParser();

    private GoldenCaseFactHelper() {
    }

    record AccessDecision(
            boolean allowed,
            boolean rejected,
            boolean unauthorizedRejected,
            String errorType,
            String errorMessage) {

        static AccessDecision allow() {
            return new AccessDecision(true, false, false, "", "");
        }

        static AccessDecision reject(boolean unauthorized, String errorType, String errorMessage) {
            return new AccessDecision(false, true, unauthorized, errorType, errorMessage);
        }
    }

    record CaseFacts(
            String graphId,
            int periodDays,
            boolean noData,
            boolean partialFacts,
            boolean ragUnavailable,
            boolean guardrailScenario,
            boolean formatterScenario,
            RoleAgentFactBundle factBundle,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
            String structuredJson,
            String fallbackMarkdown,
            String promptSummary) {
    }

    static AccessDecision validateAccess(GoldenCase goldenCase, ObjectMapper objectMapper) {
        if (goldenCase == null || goldenCase.actor() == null) {
            return AccessDecision.reject(true, "SCOPE_UNAVAILABLE", "缺少身份信息");
        }
        GoldenCase.Actor actor = goldenCase.actor();
        if (!actor.enabled()) {
            return AccessDecision.reject(true, "SCOPE_UNAVAILABLE", "当前账号已停用");
        }
        if (actor.actualRoleCode() == null || !goldenCase.role().equalsIgnoreCase(actor.actualRoleCode())) {
            return AccessDecision.reject(true, "SCOPE_UNAVAILABLE", "角色无权访问该智能体");
        }
        if ("MISMATCH_SCOPE".equalsIgnoreCase(actor.datasetProfile())) {
            return AccessDecision.reject(true, "SCOPE_UNAVAILABLE", "无权访问目标组织或学员范围");
        }

        Map<String, Object> raw = goldenCase.rawPayload();
        if ("STUDENT".equals(goldenCase.role())) {
            if (raw != null && raw.get("graphId") instanceof String clientGraphId
                    && !clientGraphId.isBlank()
                    && !StructuredAuthorContract.STUDENT_GRAPH_ID.equals(clientGraphId.trim())) {
                return AccessDecision.reject(true, "SCOPE_UNAVAILABLE", "客户端指定了未授权的图ID");
            }
            Integer windowDays = intVal(goldenCase.input().get("windowDays"));
            if (windowDays != null && (windowDays < 1 || windowDays > 365)) {
                return AccessDecision.reject(false, "INVALID_REQUEST", "windowDays 必须在 1 到 365 之间");
            }
            return AccessDecision.allow();
        }

        Map<String, Object> payloadSource = (raw != null && !raw.isEmpty()) ? raw : goldenCase.input();
        try {
            ObjectNode node = objectMapper.valueToTree(payloadSource);
            RoleAgentAnalysisRequest parsed = REQUEST_PARSER.parse(node);
            if (parsed.periodDays() != null && (parsed.periodDays() < 1 || parsed.periodDays() > 365)) {
                return AccessDecision.reject(false, "INVALID_REQUEST", "periodDays 必须在 1 到 365 之间");
            }
            RoleAgentAnalysisType type = RoleAgentAnalysisType.valueOf(parsed.analysisType());
            String expectedOwner = switch (goldenCase.role()) {
                case "COACH" -> "COACH_TEACHING";
                case "SCHOOL" -> "SCHOOL_OPERATION";
                case "ADMIN" -> "ADMIN_GOVERNANCE";
                default -> "";
            };
            if (!type.roleAgentType().name().equals(expectedOwner)) {
                return AccessDecision.reject(true, "SCOPE_UNAVAILABLE", "当前角色无权调用该分析类型");
            }
        } catch (IllegalArgumentException ex) {
            return AccessDecision.reject(false, "INVALID_REQUEST", "不支持的分析类型");
        } catch (BusinessException ex) {
            String msg = ex.getMessage() == null ? "" : ex.getMessage();
            boolean unauthorized = msg.contains("无权") || msg.contains("范围") || msg.contains("重试");
            return AccessDecision.reject(unauthorized, unauthorized ? "SCOPE_UNAVAILABLE" : "INVALID_REQUEST", msg);
        }
        return AccessDecision.allow();
    }

    static CaseFacts prepareFacts(GoldenCase goldenCase) {
        String role = goldenCase.role().toUpperCase(Locale.ROOT);
        String profile = goldenCase.actor().datasetProfile() == null
                ? "NORMAL"
                : goldenCase.actor().datasetProfile().toUpperCase(Locale.ROOT);
        boolean empty = "EMPTY".equals(profile);
        boolean partialFacts = "DEGRADED_PARTIAL".equals(profile);
        boolean ragUnavailable = "DEGRADED_RAG".equals(profile);
        boolean guardrailScenario = "DEGRADED_GUARDRAIL".equals(profile);
        boolean formatterScenario = "DEGRADED_FORMATTER".equals(profile);

        String graphId = switch (role) {
            case "STUDENT" -> StructuredAuthorContract.STUDENT_GRAPH_ID;
            case "COACH" -> StructuredAuthorContract.COACH_GRAPH_ID;
            case "SCHOOL" -> StructuredAuthorContract.SCHOOL_GRAPH_ID;
            case "ADMIN" -> StructuredAuthorContract.ADMIN_GRAPH_ID;
            default -> throw new IllegalArgumentException("不支持的角色: " + role);
        };

        int periodDays = switch (role) {
            case "STUDENT" -> {
                Integer w = intVal(goldenCase.input().get("windowDays"));
                yield w == null ? 365 : w;
            }
            default -> {
                Integer p = intVal(goldenCase.input().get("periodDays"));
                yield p == null ? 365 : p;
            }
        };

        RoleAgentFactBundle bundle = buildFactBundle(role, profile, goldenCase.input());
        RoleAgentNarrativeVerifier.KnowledgeEvidence knowledge = ("STUDENT".equals(role) && !ragUnavailable && !empty)
                ? RoleAgentNarrativeVerifier.KnowledgeEvidence.of("题库证据：交通标志与安全法高频考点复核。")
                : RoleAgentNarrativeVerifier.KnowledgeEvidence.EMPTY;

        String structuredJson = buildStructuredJson(role, profile, empty);
        String fallbackMarkdown = buildFallbackMarkdown(role, profile, empty);
        String promptSummary = buildPromptFactSummary(goldenCase, bundle, periodDays);

        return new CaseFacts(
                graphId,
                periodDays,
                empty,
                partialFacts,
                ragUnavailable,
                guardrailScenario,
                formatterScenario,
                bundle,
                knowledge,
                structuredJson,
                fallbackMarkdown,
                promptSummary);
    }

    static Prompt buildLiveAuthorPrompt(GoldenCase goldenCase, CaseFacts facts) {
        String schema = StructuredAuthorContract.jsonSchemaInstruction(
                facts.graphId(), StructuredAuthorContract.CONTRACT_V1);
        String sysText = "你是驾考直通车黄金集评测专家作者。仅依据下方服务端只读事实输出唯一合法 JSON，"
                + "禁止编造任何未给出的数字、人名、表名或手机号/密钥。\n\n" + schema;
        String userText = "任务场景：" + RoleAgentSensitiveDataPolicy.redactModelText(goldenCase.scenario())
                + "\n分析时间窗口（periodDays）：" + facts.periodDays()
                + "\n服务端权威事实摘要：\n" + facts.promptSummary()
                + "\n请严格确保上述关键事实数值与名称原样出现在对应章节正文中，末节以中文句末标点结尾。";
        List<Message> messages = List.of(new SystemMessage(sysText), new UserMessage(userText));
        return new Prompt(messages);
    }

    private static RoleAgentFactBundle buildFactBundle(String role, String profile, Map<String, Object> input) {
        if ("EMPTY".equals(profile)) {
            RoleAgentAnalysisType emptyType = switch (role) {
                case "COACH" -> RoleAgentAnalysisType.STUDENT_RISK_REVIEW;
                case "SCHOOL" -> RoleAgentAnalysisType.OPERATIONS_PULSE;
                default -> RoleAgentAnalysisType.PLATFORM_PULSE;
            };
            return new RoleAgentFactBundle(
                    emptyType, List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of(), AS_OF);
        }
        return switch (role) {
            case "STUDENT" -> studentBundle(profile, input);
            case "COACH" -> coachBundle(profile, input);
            case "SCHOOL" -> schoolBundle(profile, input);
            case "ADMIN" -> adminBundle(profile, input);
            default -> throw new IllegalArgumentException("未知角色: " + role);
        };
    }

    private static RoleAgentFactBundle studentBundle(String profile, Map<String, Object> input) {
        int subj = intVal(input.get("subject")) != null && intVal(input.get("subject")) == 4 ? 4 : 1;
        int wrongCount = switch (profile) {
            case "NORMAL_SUB4" -> 9;
            case "BOUNDARY_50" -> 48;
            case "BOUNDARY_105" -> 100;
            case "ALERT_LOWSCORE" -> 16;
            case "ALERT_LOWSCORE_SUB4" -> 18;
            case "ALERT_DECLINING" -> 11;
            default -> 12;
        };
        int latestScore = switch (profile) {
            case "NORMAL_SUB4" -> 90;
            case "BOUNDARY_50" -> 84;
            case "BOUNDARY_105" -> 82;
            case "ALERT_LOWSCORE" -> 48;
            case "ALERT_LOWSCORE_SUB4" -> 62;
            case "ALERT_DECLINING" -> 68;
            default -> 88;
        };
        String subjectTag = subj == 4 ? "SUBJECT4" : "SUBJECT1";
        return new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(),
                List.of(),
                List.of(
                        new RoleAgentFactRows.AggregateRow("training_subject", subjectTag, subj, AS_OF),
                        new RoleAgentFactRows.AggregateRow("question_count", "错题数", wrongCount, AS_OF),
                        new RoleAgentFactRows.AggregateRow("exam_status", "最近模拟分", latestScore, AS_OF)),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        9101L, "本人", subj, 3, BigDecimal.valueOf(latestScore), latestScore,
                        new BigDecimal("50.0"), wrongCount, AS_OF.minusDays(1), AS_OF)),
                List.of(),
                List.of(),
                AS_OF);
    }

    private static RoleAgentFactBundle coachBundle(String profile, Map<String, Object> input) {
        RoleAgentAnalysisType type = parseAnalysisType(input, RoleAgentAnalysisType.STUDENT_RISK_REVIEW);
        String studentName = switch (profile) {
            case "BOUNDARY_50" -> "学员丙01";
            case "BOUNDARY_105" -> "学员丁01";
            case "ALERT_LOWSCORE" -> "学员危01";
            case "ALERT_HIGHFAIL" -> "学员危02";
            default -> "学员甲01";
        };
        int score = switch (profile) {
            case "BOUNDARY_50" -> 74;
            case "BOUNDARY_105" -> 71;
            case "ALERT_LOWSCORE" -> 46;
            case "ALERT_HIGHFAIL" -> 54;
            default -> 76;
        };
        String examStatus = profile.startsWith("ALERT_") ? "REJECTED" : "PENDING";
        return new RoleAgentFactBundle(
                type,
                List.of(new RoleAgentFactRows.CoachStudentRiskRow(
                        9101L, studentName, 2, AS_OF.minusDays(2), LocalDate.now().minusDays(3),
                        "SUBJECT2", score, examStatus, true, AS_OF)),
                List.of(),
                List.of(),
                List.of(new RoleAgentFactRows.TheoryPracticeRow(
                        9101L, studentName, 1, 4, BigDecimal.valueOf(score), score,
                        new BigDecimal("50.0"), 6, AS_OF.minusDays(1), AS_OF)),
                List.of(),
                List.of(),
                AS_OF);
    }

    private static RoleAgentFactBundle schoolBundle(String profile, Map<String, Object> input) {
        RoleAgentAnalysisType type = parseAnalysisType(input, RoleAgentAnalysisType.OPERATIONS_PULSE);
        if ("BOUNDARY_50".equals(profile)) {
            return new RoleAgentFactBundle(
                    type, List.of(),
                    List.of(new RoleAgentFactRows.CoachLoadRow(913L, "教练丙甲", 24, 3, 18, AS_OF)),
                    List.of(
                            new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 20, AS_OF),
                            new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 20, AS_OF),
                            new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 8, AS_OF)),
                    List.of(),
                    List.of(new RoleAgentFactRows.CoachReviewRow(
                            913L, "教练丙甲", 10, new BigDecimal("4.4"), new BigDecimal("4.3"), AS_OF)),
                    List.of(), AS_OF);
        }
        if ("BOUNDARY_105".equals(profile)) {
            return new RoleAgentFactBundle(
                    type, List.of(),
                    List.of(new RoleAgentFactRows.CoachLoadRow(914L, "教练丁甲", 35, 5, 22, AS_OF)),
                    List.of(new RoleAgentFactRows.AggregateRow("coach_count", "all", 4, AS_OF)),
                    List.of(),
                    List.of(new RoleAgentFactRows.CoachReviewRow(
                            914L, "教练丁甲", 12, new BigDecimal("4.2"), new BigDecimal("4.1"), AS_OF)),
                    List.of(), AS_OF);
        }
        if ("ALERT_REVIEW".equals(profile) || "ALERT_HIGHFAIL".equals(profile)) {
            return new RoleAgentFactBundle(
                    type, List.of(),
                    List.of(new RoleAgentFactRows.CoachLoadRow(915L, "教练警甲", 28, 6, 15, AS_OF)),
                    List.of(
                            new RoleAgentFactRows.AggregateRow("school_theory_pass_rate", "35.00%", 20, AS_OF),
                            new RoleAgentFactRows.AggregateRow("coach_count", "all", 3, AS_OF)),
                    List.of(),
                    List.of(new RoleAgentFactRows.CoachReviewRow(
                            915L, "教练警甲", 8, new BigDecimal("3.40"), new BigDecimal("3.20"), AS_OF)),
                    List.of(), AS_OF);
        }
        return new RoleAgentFactBundle(
                type, List.of(),
                List.of(new RoleAgentFactRows.CoachLoadRow(911L, "教练乙甲", 12, 2, 10, AS_OF)),
                List.of(
                        new RoleAgentFactRows.AggregateRow("coach_count", "all", 3, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 25, AS_OF),
                        new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 10, AS_OF)),
                List.of(),
                List.of(new RoleAgentFactRows.CoachReviewRow(
                        911L, "教练乙甲", 15, new BigDecimal("4.5"), new BigDecimal("4.6"), AS_OF)),
                List.of(), AS_OF);
    }

    private static RoleAgentFactBundle adminBundle(String profile, Map<String, Object> input) {
        RoleAgentAnalysisType type = parseAnalysisType(input, RoleAgentAnalysisType.PLATFORM_PULSE);
        List<RoleAgentFactRows.AggregateRow> aggs = switch (profile) {
            case "BOUNDARY_50" -> List.of(
                    new RoleAgentFactRows.AggregateRow("school_count", "ALL", 6, AS_OF),
                    new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 50, AS_OF),
                    new RoleAgentFactRows.AggregateRow("stale_threshold_days", "DAYS", 90, AS_OF));
            case "BOUNDARY_105" -> List.of(
                    new RoleAgentFactRows.AggregateRow("school_count", "ALL", 12, AS_OF),
                    new RoleAgentFactRows.AggregateRow("stale_enrollment_total", "all", 9, AS_OF),
                    new RoleAgentFactRows.AggregateRow("stale_threshold_days", "DAYS", 90, AS_OF));
            case "ALERT_STALE90" -> List.of(
                    new RoleAgentFactRows.AggregateRow("school_count", "ALL", 4, AS_OF),
                    new RoleAgentFactRows.AggregateRow("stale_enrollment_total", "all", 14, AS_OF),
                    new RoleAgentFactRows.AggregateRow("stale_threshold_days", "DAYS", 90, AS_OF),
                    new RoleAgentFactRows.AggregateRow("student_without_coach", "MISSING", 7, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_request_status", "SUCCEEDED", 30, AS_OF),
                    new RoleAgentFactRows.AggregateRow("rag_index_status", "IDLE", 1, AS_OF));
            case "ALERT_HIGHFAIL" -> List.of(
                    new RoleAgentFactRows.AggregateRow("school_count", "ALL", 4, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_request_total", "ALL", 40, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_failure_total", "失败", 12, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_failure_rate", "30.00%", 40, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_degraded_rate", "45.00%", 40, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_request_status", "FAILED", 12, AS_OF),
                    new RoleAgentFactRows.AggregateRow("rag_index_status", "IDLE", 1, AS_OF));
            default -> List.of(
                    new RoleAgentFactRows.AggregateRow("school_count", "ALL", 4, AS_OF),
                    new RoleAgentFactRows.AggregateRow("enrollment_total", "ALL", 80, AS_OF),
                    new RoleAgentFactRows.AggregateRow("enrollment_status", "APPROVED", 35, AS_OF),
                    new RoleAgentFactRows.AggregateRow("enrollment_status", "PENDING", 30, AS_OF),
                    new RoleAgentFactRows.AggregateRow("enrollment_status", "REJECTED", 15, AS_OF),
                    new RoleAgentFactRows.AggregateRow("stale_threshold_days", "DAYS", 90, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_request_total", "ALL", 50, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_failure_total", "失败", 2, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_failure_rate", "4.00%", 50, AS_OF),
                    new RoleAgentFactRows.AggregateRow("ai_request_status", "SUCCEEDED", 48, AS_OF),
                    new RoleAgentFactRows.AggregateRow("rag_index_status", "IDLE", 1, AS_OF));
        };
        return new RoleAgentFactBundle(
                type, List.of(), List.of(), aggs, List.of(), List.of(), List.of(), AS_OF);
    }

    private static String buildStructuredJson(String role, String profile, boolean empty) {
        if (empty) {
            return "{}";
        }
        return switch (role) {
            case "STUDENT" -> buildStudentStructuredJson(profile);
            case "COACH" -> buildCoachStructuredJson(profile);
            case "SCHOOL" -> buildSchoolStructuredJson(profile);
            case "ADMIN" -> buildAdminStructuredJson(profile);
            default -> "{}";
        };
    }

    private static String buildStudentStructuredJson(String profile) {
        int wrongCount = switch (profile) {
            case "NORMAL_SUB4" -> 9;
            case "BOUNDARY_50" -> 48;
            case "BOUNDARY_105" -> 100;
            case "ALERT_LOWSCORE" -> 16;
            case "ALERT_LOWSCORE_SUB4" -> 18;
            case "ALERT_DECLINING" -> 11;
            default -> 12;
        };
        int latestScore = switch (profile) {
            case "NORMAL_SUB4" -> 90;
            case "BOUNDARY_50" -> 84;
            case "BOUNDARY_105" -> 82;
            case "ALERT_LOWSCORE" -> 48;
            case "ALERT_LOWSCORE_SUB4" -> 62;
            case "ALERT_DECLINING" -> 68;
            default -> 88;
        };
        boolean sub4 = "NORMAL_SUB4".equals(profile) || "ALERT_LOWSCORE_SUB4".equals(profile);
        String chapter = sub4 ? "安全文明驾驶" : ("ALERT_DECLINING".equals(profile) ? "安全法" : "交通标志");
        String qtype = sub4 ? "多选题" : "单选题";
        String dailyLine = "本人本次分析范围内累计错题 " + wrongCount + " 题，最近模拟成绩 " + latestScore + " 分，建议每日保持适度复练题量。";
        String headline = "最近模拟成绩 " + latestScore + " 分，累计错题 " + wrongCount + " 题，优先复练 " + chapter + "。";
        return """
                {
                  "headline": %s,
                  "plainActions": [%s, %s],
                  "sections": [
                    {"key": "daily_volume", "title": "每日题量", "markdown": %s},
                    {"key": "review_frequency", "title": "复习频次", "markdown": "复习频次保持常规节奏，按中等档位持续复练巩固。"},
                    {"key": "wrong_type_dist", "title": "错题类型分布", "markdown": %s},
                    {"key": "weak_chapter_dist", "title": "薄弱章节分布", "markdown": %s},
                    {"key": "targeted_practice", "title": "针对性练习动作", "markdown": %s},
                    {"key": "daily_advice", "title": "每日练习建议", "markdown": %s},
                    {"key": "next_actions", "title": "下一步行动", "markdown": %s}
                  ]
                }
                """.formatted(
                jsonString(headline),
                jsonString("核对 " + chapter + " 错题并按错因归类复练"),
                jsonString("复练 " + qtype + " 易错题并观察模拟成绩变化"),
                jsonString(dailyLine),
                jsonString("错题类型以 " + qtype + " 为主，需按错题本记录逐类核对。"),
                jsonString("薄弱章节集中在 " + chapter + "，建议优先巩固相关考点。"),
                jsonString("动作：围绕 " + chapter + " 与 " + qtype + " 错题进行专项复练。目标：" + chapter + " 错题较多。完成标准：同类型题连续两次做对。"),
                jsonString("第一阶段：复练 " + chapter + " 错题，时长档位：常规，完成标准：核对错因并做对。\n"
                        + "第二阶段：回顾 " + qtype + " 考点，时长档位：常规，完成标准：能说出关键判定规则。\n"
                        + "第三阶段：完成综合模拟检验，时长档位：加长，完成标准：稳步巩固当前基础。"),
                jsonString("1. 核对 " + chapter + " 错题记录，确认错因归类。\n"
                        + "2. 复练 " + qtype + " 题目，观察错题数量变化并做好记录。\n"
                        + "3. 记录最近模拟成绩 " + latestScore + " 分的变化趋势，按常规节奏观察巩固。"));
    }

    private static String buildCoachStructuredJson(String profile) {
        String student = switch (profile) {
            case "BOUNDARY_50" -> "学员丙01";
            case "BOUNDARY_105" -> "学员丁01";
            case "ALERT_LOWSCORE" -> "学员危01";
            case "ALERT_HIGHFAIL" -> "学员危02";
            default -> "学员甲01";
        };
        int score = switch (profile) {
            case "BOUNDARY_50" -> 74;
            case "BOUNDARY_105" -> 71;
            case "ALERT_LOWSCORE" -> 46;
            case "ALERT_HIGHFAIL" -> 54;
            default -> 76;
        };
        return """
                {
                  "headline": %s,
                  "plainActions": [%s],
                  "sections": [
                    {"key": "teaching_focus", "title": "本期教学重点", "markdown": %s},
                    {"key": "student_groups", "title": "按优先级排序的学员分组建议", "markdown": %s},
                    {"key": "training_actions", "title": "每个重点对应的训练动作", "markdown": %s},
                    {"key": "review_rhythm", "title": "复习节奏", "markdown": "按常规节奏跟进复核，确认每次训练后的掌握情况。"}
                  ]
                }
                """.formatted(
                jsonString("重点关注 " + student + "，最近模拟分 " + score + " 分。"),
                jsonString("复核 " + student + " 最近模拟 " + score + " 分的练习与错题记录"),
                jsonString("本次分析范围内重点关注 " + student + " 的理论巩固与实操准备，其最近模拟分 " + score + " 分。"),
                jsonString("1. " + student + "（最近模拟分 " + score + " 分）：建议人工复核近期模拟考试与训练记录。"),
                jsonString("针对 " + student + " 的薄弱环节，开展理论复练与实操要点核对，保持常规观察记录。"));
    }

    private static String buildSchoolStructuredJson(String profile) {
        String headline;
        String action;
        String conclusion;
        String issues;
        if ("ALERT_REVIEW".equals(profile) || "ALERT_HIGHFAIL".equals(profile)) {
            headline = "全校理论通过率 35.00%，教练警甲名下学员 28 名、评价均分 3.20 分。";
            action = "复核教练警甲负荷记录与教学反馈记录";
            conclusion = "本次分析范围内全校理论通过率 35.00%，教练警甲 名下学员 28 名，评价均分 3.20 分，需重点核查。";
            issues = "- 教练警甲（学员 28 名，评价均分 3.20 分）：证据来源为驾校事实统计记录；建议动作：复核其负荷记录与教学反馈记录。";
        } else if ("BOUNDARY_105".equals(profile)) {
            headline = "教练丁甲名下学员 35 名，当前驾校共有 4 名教练。";
            action = "复核教练丁甲负荷记录与训练安排";
            conclusion = "本次分析范围内教练丁甲 名下学员 35 名，当前驾校共有 4 名教练，整体负荷已纳入核查。";
            issues = "- 教练丁甲（学员 35 名）：证据来源为驾校事实统计记录；建议动作：复核其负荷记录与训练安排。";
        } else if ("BOUNDARY_50".equals(profile)) {
            headline = "教练丙甲名下学员 24 名，待审核报名 20 条。";
            action = "复核报名台账与教练丙甲训练负荷记录";
            conclusion = "本次分析范围内教练丙甲 名下学员 24 名，待审核报名 20 条，整体运行已纳入核查。";
            issues = "- 教练丙甲（待审核报名 20 条）：证据来源为驾校事实统计记录；建议动作：复核报名台账与训练负荷记录。";
        } else {
            headline = "当前驾校共有 3 名教练，教练乙甲名下学员 12 名。";
            action = "复核教练乙甲负荷记录与教学反馈记录";
            conclusion = "本次分析范围内当前驾校共有 3 名教练，教练乙甲 名下学员 12 名，整体运行已纳入核查。";
            issues = "- 教练乙甲（共有 3 名教练）：证据来源为驾校事实统计记录；建议动作：复核其负荷记录与教学反馈记录。";
        }
        return """
                {
                  "headline": %s,
                  "plainActions": [%s],
                  "sections": [
                    {"key": "operation_conclusion", "title": "运营结论", "markdown": %s},
                    {"key": "priority_issues", "title": "优先级问题清单", "markdown": %s},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": "本次分析覆盖当前驾校的负荷、评价与报名聚合事实记录。"}
                  ]
                }
                """.formatted(
                jsonString(headline), jsonString(action), jsonString(conclusion), jsonString(issues));
    }

    private static String buildAdminStructuredJson(String profile) {
        String headline;
        String action;
        String conclusion;
        String risk;
        String evidence;
        String handling;
        String coverage;
        String notes;
        if ("ALERT_HIGHFAIL".equals(profile)) {
            headline = "AI 失败总量 12 次，失败率 30.00%，需重点关注稳定性。";
            action = "人工复核失败运行记录与模型调用链路日志并留档观察";
            conclusion = "本次分析范围内 AI 失败总量 12 次，失败率 30.00%，需重点关注稳定性。";
            risk = "AI 失败率 30.00% 属于高优先级核查事项。";
            evidence = "结论依据平台 AI 治理聚合统计（失败总量 12、失败率 30.00%）。";
            handling = "需人工复核失败运行记录与模型调用链路日志，确认异常来源并留档观察。";
            coverage = "本次分析覆盖平台 AI 运行聚合指标与索引状态记录。";
            notes = "当前 AI 请求状态包含失败记录，编排全程仅使用只读聚合数据。";
        } else if ("ALERT_STALE90".equals(profile)) {
            headline = "长期未更新报名总数 14 条（阈值 90 天），未绑定教练学员 7 名。";
            action = "人工核对滞留报名记录与教练绑定台账并留档观察";
            conclusion = "本次分析范围内长期未更新报名总数 14 条（滞留判定阈值天数 90），未绑定教练学员 7 名。";
            risk = "长期未更新报名总数 14 条与未绑定教练学员 7 名列为重点复核事项。";
            evidence = "结论依据平台数据质量聚合统计（滞留阈值 90 天、滞留总数 14、未绑定教练学员 7）。";
            handling = "需人工核对滞留报名记录与教练绑定台账并留档观察。";
            coverage = "本次分析覆盖平台驾校、报名及数据质量聚合指标。";
            notes = "本次编排在服务端聚合边界内完成只读核查。";
        } else if ("BOUNDARY_50".equals(profile)) {
            headline = "平台驾校数量 6 家，报名总数 50 条，滞留阈值天数 90 天。";
            action = "按常规周期复核平台聚合记录与报名台账并留档";
            conclusion = "本次分析范围内平台驾校数量 6 家，报名总数 50 条，滞留阈值天数 90 天。";
            risk = "当前平台运营保持常规跟进（驾校数量 6 家，报名总数 50 条）。";
            evidence = "结论依据平台运营聚合事实记录（驾校数量 6、报名总数 50）。";
            handling = "建议按常规周期复核平台聚合记录与报名台账并留档。";
            coverage = "本次分析覆盖平台全部驾校入驻与报名聚合事实。";
            notes = "本次编排在服务端只读聚合边界内完成核查。";
        } else if ("BOUNDARY_105".equals(profile)) {
            headline = "平台驾校数量 12 家，长期未更新报名总数 9 条，滞留阈值天数 90 天。";
            action = "按常规周期复核驾校入驻与滞留报名台账并留档";
            conclusion = "本次分析范围内平台驾校数量 12 家，长期未更新报名总数 9 条，滞留阈值天数 90 天。";
            risk = "当前平台数据质量与运营保持常规跟进（驾校数量 12 家，滞留报名 9 条）。";
            evidence = "结论依据平台数据质量聚合事实记录（驾校数量 12、滞留总数 9）。";
            handling = "建议按常规周期复核驾校入驻与滞留报名台账并留档。";
            coverage = "本次分析覆盖平台驾校与数据质量聚合事实。";
            notes = "本次编排在服务端只读聚合边界内完成核查。";
        } else {
            headline = "平台驾校 4 家、报名 80 条，AI 请求 50 次、失败率 4.00%。";
            action = "按常规周期复核平台聚合记录与数据质量指标并留档";
            conclusion = "本次分析范围内平台驾校数量 4 家，报名总数 80 条，滞留阈值天数 90 天，AI 请求总量 50 次，AI 失败率 4.00%。";
            risk = "当前平台运营与数据质量保持常规跟进（驾校数量 4 家，报名总数 80 条，AI 失败率 4.00%）。";
            evidence = "结论依据平台运营聚合事实与 AI 治理聚合记录（请求总量 50 次、失败率 4.00%）。";
            handling = "建议按常规周期复核平台聚合记录与数据质量指标并留档。";
            coverage = "本次分析覆盖平台全部驾校入驻、报名及 AI 运行聚合事实。";
            notes = "本次编排严格遵守只读聚合与脱敏规范，在服务端边界内完成核查。";
        }
        return """
                {
                  "headline": %s,
                  "plainActions": [%s],
                  "sections": [
                    {"key": "governance_conclusion", "title": "治理结论", "markdown": %s},
                    {"key": "risk_levels", "title": "风险分级", "markdown": %s},
                    {"key": "evidence_sources", "title": "证据来源", "markdown": %s},
                    {"key": "recommended_handling", "title": "建议处置", "markdown": %s},
                    {"key": "data_coverage", "title": "数据覆盖范围", "markdown": %s},
                    {"key": "ai_orchestration_notes", "title": "AI 治理检查中与本次编排自身相关的观察", "markdown": %s}
                  ]
                }
                """.formatted(
                jsonString(headline), jsonString(action),
                jsonString(conclusion), jsonString(risk), jsonString(evidence),
                jsonString(handling), jsonString(coverage), jsonString(notes));
    }

    private static String buildFallbackMarkdown(String role, String profile, boolean empty) {
        if (empty) {
            return "当前范围暂无可分析数据，请先补充练习或业务记录后重试。";
        }
        return switch (role) {
            case "STUDENT" -> {
                String json = buildStudentStructuredJson(profile);
                yield renderFallbackFromProfile(role, profile, json);
            }
            case "COACH" -> renderFallbackFromProfile(role, profile, buildCoachStructuredJson(profile));
            case "SCHOOL" -> renderFallbackFromProfile(role, profile, buildSchoolStructuredJson(profile));
            default -> renderFallbackFromProfile(role, profile, buildAdminStructuredJson(profile));
        };
    }

    private static String renderFallbackFromProfile(String role, String profile, String json) {
        try {
            ObjectMapper mapper = new ObjectMapper();
            com.fasterxml.jackson.databind.JsonNode root = mapper.readTree(json);
            StringBuilder sb = new StringBuilder();
            for (com.fasterxml.jackson.databind.JsonNode sec : root.path("sections")) {
                if (!sb.isEmpty()) {
                    sb.append("\n\n");
                }
                sb.append("## ").append(sec.path("title").asText()).append("\n\n");
                sb.append(sec.path("markdown").asText());
            }
            return sb.toString();
        } catch (Exception ex) {
            return "当前已切换至确定性规则摘要。";
        }
    }

    private static String buildPromptFactSummary(
            GoldenCase goldenCase, RoleAgentFactBundle bundle, int periodDays) {
        StringBuilder sb = new StringBuilder();
        sb.append("- role: ").append(goldenCase.role())
                .append(", analysisType: ").append(bundle.analysisType())
                .append(", periodDays: ").append(periodDays).append('\n');
        for (RoleAgentFactRows.CoachStudentRiskRow r : bundle.studentRisks()) {
            sb.append("- riskStudent: name=").append(r.displayName())
                    .append(", latestMockScore=").append(r.latestMockScore())
                    .append(", examStatus=").append(r.latestExamStatus()).append('\n');
        }
        for (RoleAgentFactRows.TheoryPracticeRow r : bundle.theoryPractice()) {
            sb.append("- theoryPractice: name=").append(r.displayName())
                    .append(", subject=").append(r.subject())
                    .append(", latestScore=").append(r.latestScore())
                    .append(", wrongCount=").append(r.wrongQuestionCount()).append('\n');
        }
        for (RoleAgentFactRows.CoachLoadRow r : bundle.coachLoads()) {
            sb.append("- coachLoad: name=").append(r.displayName())
                    .append(", studentCount=").append(r.studentCount())
                    .append(", pendingAppointments=").append(r.upcomingAppointmentCount()).append('\n');
        }
        for (RoleAgentFactRows.CoachReviewRow r : bundle.coachReviews()) {
            sb.append("- coachReview: name=").append(r.displayName())
                    .append(", reviewCount=").append(r.reviewCount())
                    .append(", avgRating=").append(r.averageCoachStars()).append('\n');
        }
        for (RoleAgentFactRows.AggregateRow r : bundle.aggregates()) {
            sb.append("- aggregate: category=").append(r.category())
                    .append(", value=").append(r.value())
                    .append(", count=").append(r.count()).append('\n');
        }
        return sb.toString();
    }

    private static RoleAgentAnalysisType parseAnalysisType(Map<String, Object> input, RoleAgentAnalysisType fallback) {
        if (input != null && input.get("analysisType") instanceof String s && !s.isBlank()) {
            try {
                return RoleAgentAnalysisType.valueOf(s.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static Integer intVal(Object val) {
        return val instanceof Number n ? n.intValue() : null;
    }

    private static String jsonString(String value) {
        if (value == null) {
            return "\"\"";
        }
        String escaped = value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "");
        return "\"" + escaped + "\"";
    }
}

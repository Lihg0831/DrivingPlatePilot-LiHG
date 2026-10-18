package com.jiakao.ydt.agent.role.service;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPriority;
import com.jiakao.ydt.agent.role.model.RoleAgentSituation;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Builds role-specific state feedback from one already scope-filtered fact snapshot. */
@Service
public class RoleAgentSituationAssembler {

    private static final String HIGH = "HIGH";
    private static final String MEDIUM = "MEDIUM";
    private static final String LOW = "LOW";
    private static final Set<String> SAFE_STATUS_TOKENS = Set.of(
            "active", "inactive", "pending", "approved", "rejected", "cancelled",
            "completed", "submitted", "passed", "failed", "missing", "all", "normal",
            "degraded", "success", "succeeded", "ready", "indexed", "running", "timeout",
            "error", "partial", "student", "coach", "school", "admin", "enabled", "disabled",
            "open", "closed");

    public RoleAgentSituation assemble(
            AgentScope scope,
            RoleAgentAnalysisType analysisType,
            RoleAgentFactBundle facts,
            List<RoleAgentPriority> priorities) {
        if (scope == null || analysisType == null || facts == null) {
            throw new IllegalArgumentException("角色 Agent 状态总结输入不能为空");
        }
        List<RoleAgentPriority> safePriorities = priorities == null ? List.of() : priorities;
        if (hasNoUsableFacts(scope, facts)) {
            return noData(scope.agentType());
        }
        if (scope.agentType() == RoleAgentType.ADMIN_GOVERNANCE) {
            return assembleAdmin(analysisType, facts);
        }
        return assembleOperational(scope.agentType(), facts, safePriorities);
    }

    private RoleAgentSituation assembleOperational(
            RoleAgentType agentType,
            RoleAgentFactBundle facts,
            List<RoleAgentPriority> priorities) {
        long high = countPriority(priorities, HIGH);
        long medium = countPriority(priorities, MEDIUM);
        long low = countPriority(priorities, LOW);
        FactSignals factSignals = factSignals(facts);
        high += factSignals.highCount();
        medium += factSignals.mediumCount();
        String status = high > 0 ? "RISK" : medium > 0 ? "ATTENTION" : "HEALTHY";
        String role = agentType == RoleAgentType.COACH_TEACHING ? "教学" : "运营";
        List<String> signals = new ArrayList<>();
        addCountSignal(signals, HIGH, high, "高优先级事项");
        addCountSignal(signals, MEDIUM, medium, "中优先级事项");
        addCountSignal(signals, LOW, low, "低优先级事项");

        long missingAppointment = facts.studentRisks().stream()
                .filter(row -> row.lastAppointmentAt() == null)
                .count();
        long missingTraining = facts.studentRisks().stream()
                .filter(row -> row.lastTrainingDate() == null)
                .count();
        if (missingAppointment > 0) {
            signals.add(missingAppointment + " 名学员缺少近期预约记录");
        }
        if (missingTraining > 0) {
            signals.add(missingTraining + " 名学员缺少近期培训记录");
        }
        signals.addAll(factSignals.signals());
        if (signals.isEmpty()) {
            signals.add("本次范围内未发现达到阈值的异常事项");
        }

        String headline = switch (status) {
            case "RISK" -> "当前" + role + "状态存在高风险事项";
            case "ATTENTION" -> "当前" + role + "状态需要跟进";
            default -> "当前" + role + "状态总体稳定";
        };
        String detail = switch (status) {
            case "RISK" -> "本次范围内存在高优先级事实，建议由人工优先核查相关对象和近期安排。";
            case "ATTENTION" -> "本次范围内存在需要人工跟进的事实或记录缺口，建议先核对相关教学与运营记录。";
            default -> "本次范围内事实可用，暂未发现达到中高风险阈值的事项，可按周期继续观察。";
        };
        List<String> nextActions = switch (status) {
            case "RISK" -> List.of("优先核对高优先级事项的相关事实与近期安排", "补充缺失记录后重新分析");
            case "ATTENTION" -> List.of("核对需要跟进事项的教学与运营记录", "补充缺失记录后重新分析");
            default -> List.of();
        };
        return new RoleAgentSituation(status, headline, detail, signals, nextActions);
    }

    private FactSignals factSignals(RoleAgentFactBundle facts) {
        List<String> signals = new ArrayList<>();
        int high = 0;
        int medium = 0;
        for (int subject : List.of(1, 4)) {
            List<RoleAgentFactRows.TheoryPracticeRow> rows = facts.theoryPractice().stream()
                    .filter(row -> row != null && row.subject() == subject)
                    .toList();
            if (rows.isEmpty()) {
                continue;
            }
            StringBuilder signal = new StringBuilder()
                    .append("科目").append(subject)
                    .append("理论记录覆盖 ").append(rows.size()).append(" 条");
            boolean lowLatestScore = false;
            boolean mediumLatestScore = false;
            boolean lowPassRate = false;
            boolean wrongQuestions = false;
            for (RoleAgentFactRows.TheoryPracticeRow row : rows) {
                if (row.latestScore() != null) {
                    if (row.latestScore() < 60) {
                        lowLatestScore = true;
                    } else if (row.latestScore() < 80) {
                        mediumLatestScore = true;
                    }
                }
                if (row.passRate() != null
                        && row.passRate().compareTo(BigDecimal.valueOf(60)) < 0) {
                    lowPassRate = true;
                }
                if (row.wrongQuestionCount() > 0) {
                    wrongQuestions = true;
                }
            }
            if (lowLatestScore) {
                high++;
                signal.append("；最新成绩低于60");
            } else if (mediumLatestScore) {
                medium++;
                signal.append("；最新成绩处于60-79");
            }
            if (lowPassRate) {
                high++;
                signal.append("；通过率低于60%");
            }
            if (wrongQuestions) {
                medium++;
                signal.append("；存在错题");
            }
            signals.add(signal.toString());
        }

        long recentRatingCoverage = facts.coachReviews().stream()
                .filter(row -> row != null && row.recentAverageCoachStars() != null)
                .count();
        if (recentRatingCoverage > 0) {
            signals.add("最近教练评分覆盖 " + recentRatingCoverage + " 名教练");
        }
        boolean lowRecentRating = facts.coachReviews().stream()
                .filter(row -> row != null && row.recentAverageCoachStars() != null)
                .anyMatch(row -> row.recentAverageCoachStars().compareTo(BigDecimal.valueOf(4)) < 0);
        if (lowRecentRating) {
            medium++;
            signals.add("最近教练评分低于4.0");
        }
        return new FactSignals(high, medium, signals);
    }

    private RoleAgentSituation assembleAdmin(
            RoleAgentAnalysisType analysisType,
            RoleAgentFactBundle facts) {
        return switch (analysisType) {
            case PLATFORM_PULSE -> platformPulse(facts);
            case DATA_QUALITY_REVIEW -> adminIssueReview(
                    facts, "数据质量", "student_without_school", "student_without_coach", "stale_enrollment");
            case AI_GOVERNANCE_REVIEW -> aiGovernanceReview(facts);
            default -> platformPulse(facts);
        };
    }

    private RoleAgentSituation platformPulse(RoleAgentFactBundle facts) {
        List<RoleAgentFactRows.AggregateRow> issues = facts.aggregates().stream()
                .filter(row -> row != null && row.count() > 0)
                .filter(row -> isDataQualityIssue(row) || isGovernanceIssue(row))
                .toList();
        if (!issues.isEmpty()) {
            String status = issues.stream().anyMatch(row -> row.count() >= 20) ? "RISK" : "ATTENTION";
            return adminResult(status, "平台治理", issues);
        }
        List<String> signals = List.of(facts.aggregates().size() + " 类平台聚合事实可用");
        return new RoleAgentSituation(
                "HEALTHY",
                "当前平台运营数据可用",
                "本次平台聚合查询已返回事实，未对个人明细作出判断。",
                signals,
                List.of());
    }

    private RoleAgentSituation adminIssueReview(
            RoleAgentFactBundle facts,
            String domain,
            String... categories) {
        List<RoleAgentFactRows.AggregateRow> issues = facts.aggregates().stream()
                .filter(row -> containsIgnoreCase(categories, row.category()))
                .filter(row -> row.count() > 0)
                .toList();
        String status = issues.stream().anyMatch(row -> row.count() >= 20) ? "RISK"
                : issues.isEmpty() ? "HEALTHY" : "ATTENTION";
        return adminResult(status, domain, issues);
    }

    private RoleAgentSituation aiGovernanceReview(RoleAgentFactBundle facts) {
        List<RoleAgentFactRows.AggregateRow> issues = facts.aggregates().stream()
                .filter(this::isGovernanceIssue)
                .filter(row -> row.count() > 0)
                .toList();
        String status = issues.stream().anyMatch(row -> row.count() >= 20) ? "RISK"
                : issues.isEmpty() ? "HEALTHY" : "ATTENTION";
        return adminResult(status, "AI治理", issues);
    }

    private RoleAgentSituation adminResult(
            String status,
            String domain,
            List<RoleAgentFactRows.AggregateRow> issues) {
        List<String> signals = new ArrayList<>();
        for (RoleAgentFactRows.AggregateRow row : issues) {
            String category = safeCategory(row.category());
            String value = safeStatusToken(row.value());
            signals.add(category + " / " + value + "：" + row.count() + " 项");
        }
        if (signals.isEmpty()) {
            signals.add("未发现" + domain + "异常类别");
        }
        String headline = switch (status) {
            case "RISK" -> "当前" + domain + "状态存在高风险事项";
            case "ATTENTION" -> "当前" + domain + "状态需要跟进";
            default -> "当前" + domain + "状态总体稳定";
        };
        String detail = switch (status) {
            case "RISK" -> "平台聚合数据中存在达到风险阈值的" + domain + "异常，建议人工复核数据来源与处理进度。";
            case "ATTENTION" -> "平台聚合数据中存在需要人工关注的" + domain + "异常类别，建议复核数据来源。";
            default -> "本次平台聚合数据未发现达到阈值的" + domain + "异常类别。";
        };
        List<String> actions = status.equals("HEALTHY")
                ? List.of()
                : List.of("人工复核异常类别及数据来源", "补充处理记录后重新分析");
        return new RoleAgentSituation(status, headline, detail, signals, actions);
    }

    private boolean isDataQualityIssue(RoleAgentFactRows.AggregateRow row) {
        return containsIgnoreCase(
                new String[]{"student_without_school", "student_without_coach", "stale_enrollment"},
                row.category());
    }

    private boolean isGovernanceIssue(RoleAgentFactRows.AggregateRow row) {
        String category = normalize(row.category());
        String value = normalize(row.value());
        if (!(category.equals("rag_index_status")
                || category.equals("ai_degraded")
                || category.equals("ai_request_status"))) {
            return false;
        }
        return switch (category) {
            case "ai_degraded" -> !SetOf.NORMAL.contains(value);
            case "rag_index_status" -> !SetOf.SUCCESS.contains(value);
            default -> !SetOf.SUCCESS.contains(value);
        };
    }

    private boolean hasNoUsableFacts(AgentScope scope, RoleAgentFactBundle facts) {
        return scope.agentType() == RoleAgentType.ADMIN_GOVERNANCE
                ? facts.aggregates().isEmpty()
                : facts.isEmpty();
    }

    private long countPriority(List<RoleAgentPriority> priorities, String wanted) {
        return priorities.stream()
                .filter(priority -> priority != null)
                .filter(priority -> normalize(priority.priority()).equals(normalize(wanted)))
                .count();
    }

    private void addCountSignal(List<String> signals, String priority, long count, String label) {
        if (count > 0) {
            signals.add(label + " " + count + " 项");
        }
    }

    private boolean containsIgnoreCase(String[] values, String actual) {
        String normalized = normalize(actual);
        for (String value : values) {
            if (normalize(value).equals(normalized)) {
                return true;
            }
        }
        return false;
    }

    private String safeToken(String value, String fallback) {
        String safe = RoleAgentSensitiveDataPolicy.redactModelText(value)
                .replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        return safe.isBlank() ? fallback : safe;
    }

    private String safeCategory(String value) {
        String category = normalize(value);
        return switch (category) {
            case "student_without_school", "student_without_coach", "stale_enrollment",
                    "rag_index_status", "ai_degraded", "ai_request_status" -> category;
            default -> "聚合类别";
        };
    }

    private String safeStatusToken(String value) {
        String token = normalize(safeToken(value, ""));
        if (SAFE_STATUS_TOKENS.contains(token) || token.matches("subject[1-4]")) {
            return token.toUpperCase(Locale.ROOT);
        }
        return "异常状态";
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private RoleAgentSituation noData(RoleAgentType type) {
        String role = switch (type) {
            case COACH_TEACHING -> "教学";
            case SCHOOL_OPERATION -> "运营";
            case ADMIN_GOVERNANCE -> "平台治理";
        };
        return new RoleAgentSituation(
                "NO_DATA",
                "当前" + role + "范围暂无可分析数据",
                "本次分析范围内没有可用事实，暂不能判断当前状态。",
                List.of("当前范围暂无可用事实"),
                List.of("补充本范围的业务记录后重新分析"));
    }

    private static final class SetOf {
        private static final java.util.Set<String> SUCCESS = java.util.Set.of(
                "success", "succeeded", "ready", "indexed", "normal", "completed");
        private static final java.util.Set<String> NORMAL = java.util.Set.of("normal", "success", "succeeded");

        private SetOf() {
        }
    }

    private record FactSignals(int highCount, int mediumCount, List<String> signals) {
    }
}

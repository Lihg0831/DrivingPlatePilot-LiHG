package com.jiakao.ydt.agent.role.service.narrative;

import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeVerifier;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.stream.Collectors;

/**
 * 短叙事字段词表闭集与行级事实绑定校验规则（兼容格式化/摘要兜底路径，T6-4）。
 *
 * <p>同时向 {@link NarrativeVerifier} 提供共享的 {@link #factRows}、{@link #cohortNumbers}、
 * {@link #deliveryStatusTokens}、{@link #deliveryAllowedTokens} 与 {@link #deliveryVocabulary} 事实视图。</p>
 */
public final class FactLevelClaimRule {

    private static final String EXAM_STATUS_CATEGORY = "exam_status";
    private static final Set<String> EXAM_STATUS_CATEGORIES =
            Set.of(EXAM_STATUS_CATEGORY, "latestexamstatus",
                    "coach_exam_status_present", "school_exam_status_present");
    private static final Set<String> ONBOARDING_STATUS_CATEGORIES =
            Set.of("school_onboarding", "coach_onboarding", "student_onboarding",
                    "user_status", "account_status");

    private static final Set<String> ACTION_WORDS = Set.of(
            "提交", "审批", "批准", "安排", "预约", "分配", "通知", "发送", "修改状态", "变更状态",
            "写入", "保存", "创建", "删除", "更新", "submit", "approve", "schedule", "book", "assign",
            "notify", "send", "change", "update", "delete", "create", "save");

    public String verifiedOrFallback(String candidate, Set<String> allowedTokens, String fallback) {
        String safeFallback = safeFallback(fallback);
        if (candidate == null || candidate.isBlank()) {
            return safeFallback;
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(candidate);
        if (!redacted.equals(candidate) || !isSafe(redacted, allowedTokens)) {
            return safeFallback;
        }
        return bound(redacted);
    }

    public String verifiedOrFallback(
            String candidate,
            Set<String> allowedTokens,
            String fallback,
            RoleAgentFactBundle facts) {
        String safeFallback = safeFallback(fallback);
        if (candidate == null || candidate.isBlank()) {
            return safeFallback;
        }
        String redacted = RoleAgentSensitiveDataPolicy.redactModelText(candidate);
        if (!redacted.equals(candidate) || !isSafe(redacted, allowedTokens, fallback, facts)) {
            return safeFallback;
        }
        return bound(redacted);
    }

    public boolean isSafe(String candidate, Set<String> allowedTokens) {
        return isSafe(candidate, allowedTokens, null);
    }

    public boolean isSafe(
            String candidate,
            Set<String> allowedTokens,
            String deterministicSummary) {
        if (candidate == null || candidate.isBlank()) {
            return false;
        }
        if (!RoleAgentSensitiveDataPolicy.redactModelText(candidate).equals(candidate)) {
            return false;
        }
        Set<String> allowed = normalizeAllowed(allowedTokens);
        if (deterministicSummary != null
                && !numberSet(candidate).equals(numberSet(deterministicSummary))) {
            return false;
        }
        String normalized = candidate.toLowerCase(Locale.ROOT);
        for (String action : ACTION_WORDS) {
            if (normalized.contains(action.toLowerCase(Locale.ROOT))) {
                return false;
            }
        }
        for (String status : DeliveryFacts.STATUS_WORDS) {
            if (normalized.contains(status.toLowerCase(Locale.ROOT)) && !isAllowedStatus(status, allowed)) {
                return false;
            }
        }

        Matcher numberMatcher = DeliveryFacts.NUMBER.matcher(candidate);
        Set<String> allowedNumbers = allowedNumbers(allowed);
        while (numberMatcher.find()) {
            if (!allowedNumbers.contains(DeliveryFacts.numberKey(numberMatcher.group()))) {
                return false;
            }
        }

        Matcher tokenMatcher = DeliveryFacts.TOKEN.matcher(candidate);
        while (tokenMatcher.find()) {
            String token = tokenMatcher.group();
            if (token.matches("[+-]?\\d+(?:\\.\\d+)?%?")) {
                continue;
            }
            if (token.matches("[A-Za-z][A-Za-z0-9_-]*")) {
                String normalizedToken = token.toLowerCase(Locale.ROOT);
                if (!allowed.contains(normalizedToken) && !DeliveryFacts.SAFE_WORDS.contains(normalizedToken)) {
                    return false;
                }
                continue;
            }
            if (!consumeChineseRun(token, allowed)) {
                return false;
            }
        }
        return true;
    }

    public boolean isSafe(
            String candidate,
            Set<String> allowedTokens,
            String deterministicSummary,
            RoleAgentFactBundle facts) {
        return isSafe(candidate, allowedTokens, deterministicSummary)
                && isFactLevelSafe(candidate, facts);
    }

    public RoleAgentNarrativeVerifier.DeliveryVocabulary deliveryVocabulary(
            RoleAgentFactBundle trustedRoleData,
            RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence) {
        List<FactRow> rows = trustedRoleData == null ? List.of() : factRows(trustedRoleData);
        Set<String> allNumbers = DeliveryFacts.of(
                rows, knowledgeEvidence, cohortNumbers(trustedRoleData), List.of()).allNumbers();
        List<String> names = new ArrayList<>();
        Set<String> seenNames = new HashSet<>();
        for (FactRow row : rows) {
            String displayName = row.displayName();
            if (displayName == null || displayName.isBlank()) {
                continue;
            }
            if (seenNames.add(DeliveryFacts.normalizeText(displayName))) {
                names.add(displayName.trim());
            }
        }
        List<String> statuses = new ArrayList<>(deliveryStatusTokens(trustedRoleData));
        statuses.sort(Comparator.naturalOrder());
        return new RoleAgentNarrativeVerifier.DeliveryVocabulary(new ArrayList<>(allNumbers), names, statuses);
    }

    public Set<String> deliveryStatusTokens(RoleAgentFactBundle trustedRoleData) {
        Set<String> tokens = new HashSet<>();
        if (trustedRoleData == null) {
            return tokens;
        }
        for (RoleAgentFactRows.CoachStudentRiskRow row : trustedRoleData.studentRisks()) {
            if (row != null) {
                addStatusLabels(tokens, EXAM_STATUS_CATEGORY, row.latestExamStatus());
            }
        }
        for (RoleAgentFactRows.AggregateRow row : trustedRoleData.aggregates()) {
            if (row == null) {
                continue;
            }
            addStatusLabels(tokens, row.category(), row.value(), row.count());
            if (row.value() != null && !row.value().isBlank()) {
                tokens.add(DeliveryFacts.normalizeText(row.value()));
            }
        }
        return tokens;
    }

    public Set<String> deliveryAllowedTokens(RoleAgentFactBundle trustedRoleData) {
        Set<String> tokens = new HashSet<>(deliveryStatusTokens(trustedRoleData));
        if (trustedRoleData == null) {
            return tokens;
        }
        for (FactRow row : factRows(trustedRoleData)) {
            addVocabulary(tokens, row.displayName());
            tokens.addAll(row.claims());
            tokens.addAll(row.riskClaims());
        }
        for (RoleAgentFactRows.AggregateRow row : trustedRoleData.aggregates()) {
            if (row == null) {
                continue;
            }
            addVocabulary(tokens, row.category());
            addVocabulary(tokens, row.value());
            addVocabulary(tokens, row.count());
        }
        for (String caveat : trustedRoleData.caveats()) {
            addVocabulary(tokens, caveat);
        }
        addVocabulary(tokens, trustedRoleData.dataAsOf());
        return tokens;
    }

    List<FactRow> factRows(RoleAgentFactBundle facts) {
        List<FactRow> rows = new ArrayList<>();
        facts.studentRisks().stream().filter(Objects::nonNull)
                .map(row -> {
                    Set<String> claims = claimValues(row.displayName(), row.learningStage(),
                            row.latestTrainingSubject(), row.latestMockScore(), row.latestExamStatus(),
                            row.coachAssigned());
                    addStatusLabels(claims, EXAM_STATUS_CATEGORY, row.latestExamStatus());
                    return new FactRow(row.studentId(), row.displayName(), claims,
                            claimNumbers(row.learningStage(), row.latestMockScore()),
                            studentRiskClaims(row));
                })
                .forEach(rows::add);
        facts.coachLoads().stream().filter(Objects::nonNull)
                .map(row -> new FactRow(row.coachId(), row.displayName(),
                        claimValues(row.displayName(), row.studentCount(), row.upcomingAppointmentCount(),
                                row.trainingCount()),
                        claimNumbers(row.studentCount(), row.upcomingAppointmentCount(), row.trainingCount()),
                        loadRiskClaims(row)))
                .forEach(rows::add);
        facts.theoryPractice().stream().filter(Objects::nonNull)
                .map(row -> new FactRow(row.studentId(), row.displayName(),
                        claimValues(row.displayName(), subjectLabel(row.subject()), row.subject(), row.attempts(),
                                row.averageScore(), row.latestScore(), row.passRate(), row.wrongQuestionCount(),
                                row.wrongBookQuestionCount()),
                        theoryNumbers(row),
                        theoryRiskClaims(row)))
                .forEach(rows::add);
        facts.coachReviews().stream().filter(Objects::nonNull)
                .map(row -> new FactRow(row.coachId(), row.displayName(),
                        claimValues(row.displayName(), row.reviewCount(), row.averageCoachStars(),
                                row.recentAverageCoachStars()),
                        claimNumbers(row.reviewCount(), row.averageCoachStars(), row.recentAverageCoachStars()),
                        reviewRiskClaims(row)))
                .forEach(rows::add);
        facts.aggregates().stream().filter(Objects::nonNull)
                .map(row -> {
                    Set<String> claims = claimValues(row.category(), row.value(), row.count());
                    addStatusLabels(claims, row.category(), row.value(), row.count());
                    return new FactRow(null, row.category(), claims,
                            claimNumbers(row.value(), row.count()), Set.of());
                })
                .forEach(rows::add);
        return rows;
    }

    Set<String> cohortNumbers(RoleAgentFactBundle trustedRoleData) {
        if (trustedRoleData == null) {
            return Set.of();
        }
        Set<String> numbers = new LinkedHashSet<>();
        List<RoleAgentFactRows.AggregateRow> aggregates = trustedRoleData.aggregates();
        int nonNullRows = 0;
        int nonThresholdRows = 0;
        Set<String> distinctCategories = new LinkedHashSet<>();
        for (RoleAgentFactRows.AggregateRow row : aggregates) {
            if (row == null) {
                continue;
            }
            nonNullRows++;
            if (row.category() != null && !row.category().isBlank()) {
                String catLower = row.category().trim().toLowerCase(Locale.ROOT);
                distinctCategories.add(catLower);
                if (!"stale_threshold_days".equals(catLower)) {
                    nonThresholdRows++;
                }
            }
            for (String number : claimNumbers(row.value(), row.count())) {
                numbers.add(DeliveryFacts.numberKey(number));
            }
        }
        if (nonNullRows > 0) {
            numbers.add(String.valueOf(nonNullRows));
            numbers.add(String.valueOf(nonThresholdRows));
            numbers.add(String.valueOf(distinctCategories.size()));
        }
        return numbers;
    }

    private boolean isFactLevelSafe(String candidate, RoleAgentFactBundle facts) {
        if (facts == null) {
            return true;
        }
        List<FactRow> rows = factRows(facts);
        if (rows.isEmpty()) {
            return true;
        }
        List<String> clauses = splitClauses(candidate);
        Set<String> claimedNames = new HashSet<>();
        for (String clause : clauses) {
            List<FactRow> mentioned = rows.stream()
                    .filter(row -> containsPersonName(clause, row.displayName()))
                    .toList();
            if (mentioned.isEmpty()) {
                continue;
            }
            Set<String> names = mentioned.stream()
                    .map(FactRow::displayName)
                    .filter(name -> name != null && !name.isBlank())
                    .map(DeliveryFacts::normalizeText)
                    .collect(Collectors.toSet());
            for (String name : names) {
                List<FactRow> sameName = rows.stream()
                        .filter(row -> DeliveryFacts.normalizeText(row.displayName()).equals(name))
                        .toList();
                if (hasAmbiguousIdentity(sameName)) {
                    return false;
                }
                if (!claimedNames.add(name)) {
                    return false;
                }
            }
            if (numericClaimCount(clause) > 1) {
                return false;
            }
            List<FactRow> matching = mentioned.stream()
                    .filter(row -> row.claimsMatch(clause))
                    .toList();
            if (matching.size() != 1) {
                return false;
            }
        }
        return true;
    }

    private void addVocabulary(Set<String> tokens, Object value) {
        if (value == null) {
            return;
        }
        String text = String.valueOf(value);
        if (!text.isBlank()) {
            tokens.add(DeliveryFacts.normalizeText(text));
        }
        Matcher matcher = DeliveryFacts.TOKEN.matcher(text);
        while (matcher.find()) {
            tokens.add(DeliveryFacts.normalizeText(matcher.group()));
        }
    }

    private int numericClaimCount(String clause) {
        String withoutSubject = DeliveryFacts.SUBJECT.matcher(clause).replaceAll("");
        Matcher matcher = DeliveryFacts.NUMBER.matcher(withoutSubject);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private boolean hasAmbiguousIdentity(List<FactRow> rows) {
        if (rows.size() <= 1) {
            return false;
        }
        if (rows.stream().anyMatch(row -> row.stableId() == null)) {
            return true;
        }
        return rows.stream().map(FactRow::stableId).distinct().count() > 1;
    }

    private Set<String> theoryNumbers(RoleAgentFactRows.TheoryPracticeRow row) {
        Set<String> numbers = claimNumbers(row.subject(), row.attempts(), row.averageScore(), row.latestScore(),
                row.passRate(), row.wrongQuestionCount(), row.wrongBookQuestionCount());
        numbers.addAll(claimNumbers(row.wrongBookBreakdownCounts().toArray()));
        return numbers;
    }

    private Set<String> studentRiskClaims(RoleAgentFactRows.CoachStudentRiskRow row) {
        Set<String> claims = new HashSet<>();
        if (!row.coachAssigned()) {
            claims.addAll(Set.of("未绑定", "缺失", "风险", "优先", "关注"));
        }
        if (row.latestMockScore() != null && row.latestMockScore() < 60) {
            claims.addAll(Set.of("高", "高风险", "风险", "低分", "优先", "关注"));
        } else if (row.latestMockScore() != null && row.latestMockScore() < 80) {
            claims.addAll(Set.of("中", "中风险", "风险", "关注"));
        }
        if (row.lastAppointmentAt() == null || row.lastTrainingDate() == null) {
            claims.addAll(Set.of("缺失", "不足", "风险", "关注"));
        }
        if (row.latestExamStatus() != null && row.latestExamStatus().equalsIgnoreCase("FAILED")) {
            claims.addAll(Set.of("未通过", "风险", "优先", "关注"));
        }
        return claims;
    }

    private Set<String> loadRiskClaims(RoleAgentFactRows.CoachLoadRow row) {
        Set<String> claims = new HashSet<>();
        if (row.studentCount() >= 50 || row.upcomingAppointmentCount() >= 20) {
            claims.addAll(Set.of("高", "高风险", "风险", "优先", "关注"));
        } else if (row.studentCount() >= 30 || row.upcomingAppointmentCount() >= 10
                || row.trainingCount() == 0 && row.studentCount() > 0) {
            claims.addAll(Set.of("中", "中风险", "风险", "关注"));
        }
        return claims;
    }

    private Set<String> theoryRiskClaims(RoleAgentFactRows.TheoryPracticeRow row) {
        Set<String> claims = new HashSet<>();
        boolean high = row.latestScore() != null && row.latestScore() < 60
                || row.passRate() != null && row.passRate().compareTo(BigDecimal.valueOf(60)) < 0;
        boolean medium = row.latestScore() != null && row.latestScore() >= 60 && row.latestScore() < 80
                || row.wrongQuestionCount() > 0;
        if (high) {
            claims.addAll(Set.of("高", "高风险", "风险", "弱", "弱分数", "低分", "优先", "关注"));
        } else if (medium) {
            claims.addAll(Set.of("中", "中风险", "风险", "弱", "弱分数", "错题", "关注"));
        }
        return claims;
    }

    private Set<String> reviewRiskClaims(RoleAgentFactRows.CoachReviewRow row) {
        if (row.recentAverageCoachStars() != null
                && row.recentAverageCoachStars().compareTo(BigDecimal.valueOf(4)) < 0) {
            return Set.of("中", "中风险", "风险", "关注", "低分");
        }
        return Set.of();
    }

    private List<String> splitClauses(String candidate) {
        return Arrays.stream(candidate.split("[，。；、,;:：!?！？\\n\\r]+|(?<!\\d)\\.(?!\\d)"))
                .map(String::trim)
                .filter(clause -> !clause.isBlank())
                .toList();
    }

    private boolean containsPersonName(String clause, String displayName) {
        return displayName != null && !displayName.isBlank()
                && clause.contains(displayName);
    }

    private Set<String> claimValues(Object... values) {
        Set<String> claims = new HashSet<>();
        for (Object value : values) {
            if (value == null) {
                continue;
            }
            String text = String.valueOf(value);
            claims.add(DeliveryFacts.normalizeText(text));
            addStatusLabels(claims, null, text);
            if (value instanceof Integer subject && (subject == 1 || subject == 4)) {
                claims.add(DeliveryFacts.normalizeText(subjectLabel(subject)));
                claims.add(DeliveryFacts.normalizeText(subjectChineseLabel(subject)));
            }
        }
        return claims;
    }

    private void addStatusLabels(Set<String> claims, String category, String value) {
        addStatusLabels(claims, category, value, null);
    }

    private void addStatusLabels(Set<String> claims, String category, String value, Long count) {
        boolean nonZeroAnomaly = isNonZeroAnomaly(value, count);
        if (category != null) {
            String catNorm = category.trim().toLowerCase(Locale.ROOT);
            switch (catNorm) {
                case "enrollment_non_approved_total", "enrollment_non_approved_rate" -> claims.add("未通过");
                case "ai_degraded_total", "ai_degraded_rate", "ai_degraded" -> {
                    claims.addAll(Set.of("已降级", "降级"));
                    if (nonZeroAnomaly) {
                        claims.add("异常");
                    }
                }
                case "ai_failure_total", "ai_failure_rate" -> {
                    claims.add("失败");
                    if (nonZeroAnomaly) {
                        claims.add("异常");
                    }
                }
                case "student_without_school", "student_without_coach",
                     "stale_enrollment", "stale_enrollment_total" -> {
                    if (nonZeroAnomaly) {
                        claims.add("异常");
                    }
                }
                default -> {
                    // Category-neutral status labels handled by value switch below.
                }
            }
        }
        if (value == null) {
            return;
        }
        switch (value.toUpperCase(Locale.ROOT)) {
            case "PENDING", "RUNNING" -> claims.add("待处理");
            case "SUBMITTED" -> claims.add("已提交");
            case "APPROVED" -> claims.add("已批准");
            case "COMPLETED", "PASSED", "SUCCEEDED", "SUCCESS" -> claims.addAll(Set.of("已完成", "成功"));
            case "FAILED", "ERROR", "TIMEOUT", "失败" -> claims.addAll(Set.of("异常", "失败", "未通过"));
            case "REJECTED" -> addRejectedLabels(claims, category);
            case "DEGRADED", "MISSING", "PARTIAL" -> claims.addAll(Set.of("异常", "已降级"));
            case "ACTIVE", "READY", "OPEN", "ENABLED", "INDEXED", "NORMAL" -> claims.addAll(Set.of("正常", "已启用"));
            case "INACTIVE", "DISABLED", "CLOSED" -> claims.addAll(Set.of("未启用", "已停用"));
            case "1" -> {
                if (isOnboardingStatusCategory(category)) {
                    claims.addAll(Set.of("正常", "已启用"));
                }
            }
            case "0" -> {
                if (isOnboardingStatusCategory(category)) {
                    claims.addAll(Set.of("未启用", "已停用"));
                }
            }
            default -> {
                // Unknown status labels remain constrained to the raw value.
            }
        }
    }

    private static boolean isOnboardingStatusCategory(String category) {
        return category != null
                && ONBOARDING_STATUS_CATEGORIES.contains(category.trim().toLowerCase(Locale.ROOT));
    }

    private static boolean isNonZeroAnomaly(String value, Long count) {
        if (value != null) {
            String trimmed = value.trim();
            if (trimmed.endsWith("%")) {
                try {
                    return new BigDecimal(trimmed.substring(0, trimmed.length() - 1).trim())
                            .compareTo(BigDecimal.ZERO) > 0;
                } catch (NumberFormatException ignored) {
                    // Fall through to count check.
                }
            }
        }
        return count == null || count > 0L;
    }

    private void addRejectedLabels(Set<String> claims, String category) {
        claims.add("异常");
        if (isExamStatusCategory(category)) {
            claims.add("未通过");
            return;
        }
        claims.add("已拒绝");
    }

    private static boolean isExamStatusCategory(String category) {
        return category != null
                && EXAM_STATUS_CATEGORIES.contains(category.trim().toLowerCase(Locale.ROOT));
    }

    private Set<String> claimNumbers(Object... values) {
        Set<String> numbers = new HashSet<>();
        for (Object value : values) {
            if (value == null) {
                continue;
            }
            Matcher matcher = DeliveryFacts.NUMBER.matcher(String.valueOf(value));
            while (matcher.find()) {
                numbers.add(DeliveryFacts.normalizeText(matcher.group()));
            }
        }
        return numbers;
    }

    private String subjectLabel(Integer subject) {
        return subject == null ? "" : "科目" + subject;
    }

    private String subjectChineseLabel(Integer subject) {
        return switch (subject == null ? 0 : subject) {
            case 1 -> "科目一";
            case 4 -> "科目四";
            default -> "";
        };
    }

    private boolean isAllowedStatus(String status, Set<String> allowed) {
        String normalizedStatus = status.toLowerCase(Locale.ROOT);
        return allowed.stream().anyMatch(token -> token.contains(normalizedStatus));
    }

    private Set<String> numberSet(String value) {
        Set<String> numbers = new HashSet<>();
        Matcher matcher = DeliveryFacts.NUMBER.matcher(value == null ? "" : value);
        while (matcher.find()) {
            numbers.add(DeliveryFacts.numberKey(matcher.group()));
        }
        return numbers;
    }

    private static Set<String> allowedNumbers(Set<String> allowed) {
        Set<String> numbers = new HashSet<>();
        for (String token : allowed) {
            if (token != null && DeliveryFacts.NUMBER.matcher(token).matches()) {
                numbers.add(DeliveryFacts.numberKey(token));
            }
        }
        return numbers;
    }

    private boolean consumeChineseRun(String run, Set<String> allowed) {
        List<String> vocabulary = new ArrayList<>(DeliveryFacts.SAFE_WORDS);
        vocabulary.addAll(allowed);
        vocabulary.sort(Comparator.comparingInt(String::length).reversed());
        int offset = 0;
        while (offset < run.length()) {
            String match = null;
            for (String token : vocabulary) {
                if (!token.isBlank() && run.startsWith(token, offset)) {
                    match = token;
                    break;
                }
            }
            if (match == null) {
                return false;
            }
            offset += match.length();
        }
        return true;
    }

    private Set<String> normalizeAllowed(Set<String> allowedTokens) {
        Set<String> normalized = new HashSet<>();
        if (allowedTokens != null) {
            for (String token : allowedTokens) {
                if (token != null && !token.isBlank()) {
                    normalized.add(token.toLowerCase(Locale.ROOT));
                }
            }
        }
        return normalized;
    }

    private String safeFallback(String fallback) {
        String safe = RoleAgentSensitiveDataPolicy.redactModelText(fallback == null ? "" : fallback);
        return bound(safe);
    }

    private String bound(String value) {
        String normalized = value == null ? "" : value.replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        if (normalized.codePointCount(0, normalized.length()) <= 180) {
            return normalized;
        }
        return normalized.substring(0, normalized.offsetByCodePoints(0, 180));
    }

    record FactRow(
            Long stableId,
            String displayName,
            Set<String> claims,
            Set<String> numbers,
            Set<String> riskClaims) {

        boolean claimsMatch(String clause) {
            Matcher matcher = DeliveryFacts.NUMBER.matcher(clause);
            while (matcher.find()) {
                if (!numbers.contains(matcher.group().toLowerCase(Locale.ROOT))) {
                    return false;
                }
            }
            Matcher subjectMatcher = DeliveryFacts.SUBJECT.matcher(clause);
            while (subjectMatcher.find()) {
                if (!claims.contains(subjectMatcher.group().toLowerCase(Locale.ROOT))) {
                    return false;
                }
            }
            String normalizedClause = clause.toLowerCase(Locale.ROOT);
            for (String riskWord : DeliveryFacts.RISK_WORDS) {
                if (normalizedClause.contains(riskWord)
                        && !riskClaims.contains(riskWord.toLowerCase(Locale.ROOT))) {
                    return false;
                }
            }
            for (String statusWord : DeliveryFacts.STATUS_WORDS) {
                String normalizedStatusWord = statusWord.toLowerCase(Locale.ROOT);
                if (normalizedClause.contains(normalizedStatusWord)
                        && !claims.contains(normalizedStatusWord)
                        && !riskClaims.contains(normalizedStatusWord)) {
                    return false;
                }
            }
            return true;
        }
    }
}

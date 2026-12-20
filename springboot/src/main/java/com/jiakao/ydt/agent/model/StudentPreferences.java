package com.jiakao.ydt.agent.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.jiakao.ydt.common.exception.BusinessException;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 学员端 Agent 个性化备考偏好（随请求按次提交，零数据库表变更）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record StudentPreferences(
        @JsonFormat(pattern = "yyyy-MM-dd")
        LocalDate targetExamDate,
        Integer dailyMinutes,
        String studyPace,
        List<String> focusAreas,
        String reportStyle
) {

    public static final int MIN_DAILY_MINUTES = 10;
    public static final int MAX_DAILY_MINUTES = 180;
    public static final int MAX_EXAM_DATE_DAYS_AHEAD = 365;
    public static final int MAX_FOCUS_AREAS = 4;

    public static final String STUDY_PACE_RELAXED = "RELAXED";
    public static final String STUDY_PACE_BALANCED = "BALANCED";
    public static final String STUDY_PACE_SPRINT = "SPRINT";
    public static final Map<String, String> STUDY_PACE_LABELS = Map.of(
            STUDY_PACE_RELAXED, "轻松",
            STUDY_PACE_BALANCED, "常规",
            STUDY_PACE_SPRINT, "冲刺"
    );
    public static final Set<String> ALLOWED_STUDY_PACES = Set.of(
            STUDY_PACE_RELAXED, STUDY_PACE_BALANCED, STUDY_PACE_SPRINT
    );

    public static final String FOCUS_WRONG_BOOK = "WRONG_BOOK";
    public static final String FOCUS_MOCK_SCORE = "MOCK_SCORE";
    public static final String FOCUS_TRICKY_RULES = "TRICKY_RULES";
    public static final String FOCUS_SPEED_ACCURACY = "SPEED_ACCURACY";
    public static final Map<String, String> FOCUS_AREA_LABELS = Map.of(
            FOCUS_WRONG_BOOK, "清错题",
            FOCUS_MOCK_SCORE, "提模拟分",
            FOCUS_TRICKY_RULES, "易混交规口诀",
            FOCUS_SPEED_ACCURACY, "提速防粗心"
    );
    public static final Set<String> ALLOWED_FOCUS_AREAS = Set.of(
            FOCUS_WRONG_BOOK, FOCUS_MOCK_SCORE, FOCUS_TRICKY_RULES, FOCUS_SPEED_ACCURACY
    );

    public static final String REPORT_STYLE_CONCISE = "CONCISE";
    public static final String REPORT_STYLE_DETAILED = "DETAILED";
    public static final String REPORT_STYLE_ENCOURAGING = "ENCOURAGING";
    public static final Map<String, String> REPORT_STYLE_LABELS = Map.of(
            REPORT_STYLE_CONCISE, "精简清单",
            REPORT_STYLE_DETAILED, "详细拆解",
            REPORT_STYLE_ENCOURAGING, "鼓励陪伴"
    );
    public static final Set<String> ALLOWED_REPORT_STYLES = Set.of(
            REPORT_STYLE_CONCISE, REPORT_STYLE_DETAILED, REPORT_STYLE_ENCOURAGING
    );

    public StudentPreferences {
        focusAreas = focusAreas == null
                ? List.of()
                : focusAreas.stream().filter(Objects::nonNull).toList();
    }

    public static StudentPreferences normalize(StudentPreferences raw) {
        return normalize(raw, LocalDate.now());
    }

    public static StudentPreferences normalize(StudentPreferences raw, LocalDate today) {
        if (raw == null) {
            return null;
        }
        LocalDate effectiveToday = today == null ? LocalDate.now() : today;
        LocalDate examDate = raw.targetExamDate();
        if (examDate != null) {
            if (examDate.isBefore(effectiveToday)
                    || examDate.isAfter(effectiveToday.plusDays(MAX_EXAM_DATE_DAYS_AHEAD))) {
                throw new BusinessException(400, "targetExamDate 必须在今天至未来 365 天之间");
            }
        }
        Integer minutes = raw.dailyMinutes();
        if (minutes != null && (minutes < MIN_DAILY_MINUTES || minutes > MAX_DAILY_MINUTES)) {
            throw new BusinessException(400, "dailyMinutes 必须在 10 到 180 分钟之间");
        }
        String pace = normalizeEnum(raw.studyPace(), ALLOWED_STUDY_PACES, "studyPace");
        List<String> normalizedFocus = normalizeFocusAreas(raw.focusAreas());
        String style = normalizeEnum(raw.reportStyle(), ALLOWED_REPORT_STYLES, "reportStyle");

        StudentPreferences normalized = new StudentPreferences(examDate, minutes, pace, normalizedFocus, style);
        return normalized.isEmpty() ? null : normalized;
    }

    public boolean isEmpty() {
        boolean noFocus = focusAreas == null
                || focusAreas.stream().allMatch(item -> item == null || item.isBlank());
        return targetExamDate == null
                && dailyMinutes == null
                && (studyPace == null || studyPace.isBlank())
                && noFocus
                && (reportStyle == null || reportStyle.isBlank());
    }

    public String canonicalKey() {
        if (isEmpty()) {
            return "";
        }
        String datePart = targetExamDate == null ? "" : DateTimeFormatter.ISO_LOCAL_DATE.format(targetExamDate);
        String minutesPart = dailyMinutes == null ? "" : String.valueOf(dailyMinutes);
        String pacePart = studyPace == null ? "" : studyPace.trim().toUpperCase(Locale.ROOT);
        String focusPart = focusAreas == null ? "" : focusAreas.stream()
                .filter(Objects::nonNull)
                .map(s -> s.trim().toUpperCase(Locale.ROOT))
                .filter(s -> !s.isEmpty())
                .distinct()
                .sorted()
                .collect(Collectors.joining(","));
        String stylePart = reportStyle == null ? "" : reportStyle.trim().toUpperCase(Locale.ROOT);
        return "date=" + datePart
                + "|min=" + minutesPart
                + "|pace=" + pacePart
                + "|focus=" + focusPart
                + "|style=" + stylePart;
    }

    public Map<String, Object> toSummaryMap() {
        if (isEmpty()) {
            return Map.of();
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        if (targetExamDate != null) {
            summary.put("targetExamDate", DateTimeFormatter.ISO_LOCAL_DATE.format(targetExamDate));
        }
        if (dailyMinutes != null) {
            summary.put("dailyMinutes", dailyMinutes);
        }
        if (studyPace != null && !studyPace.isBlank()) {
            summary.put("studyPace", studyPace);
        }
        if (focusAreas != null && !focusAreas.isEmpty()) {
            List<String> cleanFocus = focusAreas.stream()
                    .filter(Objects::nonNull)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
            if (!cleanFocus.isEmpty()) {
                summary.put("focusAreas", cleanFocus);
            }
        }
        if (reportStyle != null && !reportStyle.isBlank()) {
            summary.put("reportStyle", reportStyle);
        }
        return Collections.unmodifiableMap(summary);
    }

    public String toChineseSummary() {
        if (isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        if (targetExamDate != null) {
            parts.add("目标考期：" + DateTimeFormatter.ISO_LOCAL_DATE.format(targetExamDate));
        }
        if (dailyMinutes != null) {
            parts.add("每日时长：" + dailyMinutes + "分钟");
        }
        if (studyPace != null && !studyPace.isBlank()) {
            parts.add("备考节奏：" + STUDY_PACE_LABELS.getOrDefault(studyPace, studyPace));
        }
        if (focusAreas != null && !focusAreas.isEmpty()) {
            String labels = focusAreas.stream()
                    .filter(Objects::nonNull)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(code -> FOCUS_AREA_LABELS.getOrDefault(code, code))
                    .collect(Collectors.joining("、"));
            if (!labels.isEmpty()) {
                parts.add("关注侧重：" + labels);
            }
        }
        if (reportStyle != null && !reportStyle.isBlank()) {
            parts.add("报告风格：" + REPORT_STYLE_LABELS.getOrDefault(reportStyle, reportStyle));
        }
        return String.join("；", parts);
    }

    private static String normalizeEnum(String raw, Set<String> allowed, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) {
            throw new BusinessException(400, fieldName + " 不支持该取值: " + truncateForMessage(normalized));
        }
        return normalized;
    }

    private static List<String> normalizeFocusAreas(List<String> rawAreas) {
        if (rawAreas == null || rawAreas.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> deduped = new LinkedHashSet<>();
        for (String item : rawAreas) {
            if (item == null || item.isBlank()) {
                continue;
            }
            String normalized = item.trim().toUpperCase(Locale.ROOT);
            if (!ALLOWED_FOCUS_AREAS.contains(normalized)) {
                throw new BusinessException(400, "focusAreas 不支持该取值: " + truncateForMessage(normalized));
            }
            deduped.add(normalized);
            if (deduped.size() > MAX_FOCUS_AREAS) {
                throw new BusinessException(400, "focusAreas 最多支持 " + MAX_FOCUS_AREAS + " 项");
            }
        }
        return deduped.isEmpty() ? List.of() : List.copyOf(deduped);
    }

    private static String truncateForMessage(String value) {
        String sanitized = value.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
        int maxCodePoints = 32;
        if (sanitized.codePointCount(0, sanitized.length()) <= maxCodePoints) {
            return sanitized;
        }
        return sanitized.substring(0, sanitized.offsetByCodePoints(0, maxCodePoints)) + "...";
    }
}

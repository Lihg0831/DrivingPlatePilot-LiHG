package com.jiakao.ydt.agent.student;

import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 学员端 Agent 确定性学情诊断摘要（纯计算、无 LLM、不可变）。
 */
public record StudentDiagnosticSummary(
        ReadinessLevel readinessLevel,
        PaceDiagnosis paceDiagnosis,
        TimePressure timePressure,
        LocalDate effectiveExamDate,
        String examDateSource,
        Integer daysToExam,
        List<String> highRiskOverlapChapters,
        int stubbornWrongCount,
        Integer averageSecondsPerQuestion,
        Integer fullExamAverageDurationMinutes
) {

    public StudentDiagnosticSummary {
        Objects.requireNonNull(readinessLevel, "readinessLevel");
        Objects.requireNonNull(paceDiagnosis, "paceDiagnosis");
        Objects.requireNonNull(timePressure, "timePressure");
        examDateSource = examDateSource == null ? "" : examDateSource;
        daysToExam = daysToExam == null ? null : Math.max(0, daysToExam);
        highRiskOverlapChapters = highRiskOverlapChapters == null
                ? List.of()
                : List.copyOf(highRiskOverlapChapters.stream().filter(Objects::nonNull).toList());
        stubbornWrongCount = Math.max(0, stubbornWrongCount);
    }

    /**
     * 返回供 {@code diagnosis_overview} 分节双域校验使用的客观时效数字集合（不含任何每日题量配额）。
     */
    public Set<String> diagnosticTimingNumbers() {
        LinkedHashSet<String> numbers = new LinkedHashSet<>();
        if (daysToExam != null) {
            numbers.add(String.valueOf(daysToExam));
        }
        if (averageSecondsPerQuestion != null) {
            numbers.add(String.valueOf(averageSecondsPerQuestion));
        }
        if (fullExamAverageDurationMinutes != null) {
            numbers.add(String.valueOf(fullExamAverageDurationMinutes));
        }
        return numbers.isEmpty() ? Set.of() : Collections.unmodifiableSet(numbers);
    }

    public enum ReadinessLevel {
        NOT_STARTED("待开始模拟"),
        NEEDS_FOUNDATION("基础筑牢"),
        CONSOLIDATING("查漏补缺"),
        EXAM_READY("备考稳态");

        private final String label;

        ReadinessLevel(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public enum PaceDiagnosis {
        INSUFFICIENT_DATA("暂无用时样本"),
        TOO_FAST_CARELESS("答题偏快易审题失误"),
        BALANCED("答题节奏稳健"),
        SLOW_HESITANT("单题用时偏长");

        private final String label;

        PaceDiagnosis(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public enum TimePressure {
        SPRINT("考前冲刺"),
        STANDARD("稳步提分"),
        LONG_TERM("长期备考");

        private final String label;

        TimePressure(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }
}

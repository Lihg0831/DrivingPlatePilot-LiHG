package com.jiakao.ydt.agent.coach;

import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 教练端 Agent v2 与实时监测引擎共用的学员全景确定性事实模型（按科目独立聚合，零 PII）。
 */
public final class CoachStudentDetailFacts {

    private CoachStudentDetailFacts() {
    }

    public record SubjectMockStats(
            int subject,
            int attempts,
            Double averageScore,
            Integer latestScore,
            Double passRate,
            int wrongQuestionCount,
            int stubbornWrongCount,
            LocalDateTime lastMockAt) {

        public static SubjectMockStats empty(int subject) {
            return new SubjectMockStats(subject, 0, null, null, null, 0, 0, null);
        }

        public boolean hasHistory() {
            return attempts > 0;
        }
    }

    public record SubjectRealExamStats(
            String examSubject,
            int attempts,
            int failCount,
            int passCount,
            String latestStatus,
            Integer latestScore,
            LocalDate latestExamDate,
            LocalDate upcomingExamDate) {

        public String subjectLabel() {
            return subjectChineseLabel(examSubject);
        }
    }

    public record StudentPortrait(
            Long studentId,
            Long userId,
            String displayName,
            int learningStage,
            LocalDate enrollDate,
            SubjectMockStats subject1Mock,
            SubjectMockStats subject4Mock,
            List<SubjectRealExamStats> realExams,
            String worstRepeatSubject,
            int worstRepeatAttempts,
            int worstRepeatFails,
            String latestRealExamSubject,
            String latestRealExamStatus,
            Integer latestRealExamScore,
            LocalDate latestRealExamDate,
            String upcomingExamSubject,
            LocalDate upcomingExamDate,
            int recent14dTrainingCount,
            double recent14dTrainingHours,
            int recent14dSubject2Trainings,
            int recent14dSubject3Trainings,
            int windowTrainingCount,
            double windowTrainingHours,
            Double averageTrainingScore,
            LocalDate lastTrainingDate,
            int upcomingAppointmentCount,
            LocalDateTime lastAppointmentAt,
            Integer daysSinceLastActivity) {

        public StudentPortrait {
            displayName = sanitizeName(displayName);
            subject1Mock = subject1Mock == null ? SubjectMockStats.empty(1) : subject1Mock;
            subject4Mock = subject4Mock == null ? SubjectMockStats.empty(4) : subject4Mock;
            realExams = realExams == null ? List.of() : List.copyOf(realExams);
        }

        public SubjectMockStats mockStatsForSubject(int subject) {
            return subject == 4 ? subject4Mock : subject1Mock;
        }

        public String stageLabel() {
            return stageChineseLabel(learningStage);
        }

        public boolean hasUpcomingExamWithinDays(LocalDate today, int days) {
            if (upcomingExamDate == null || today == null) {
                return false;
            }
            return !upcomingExamDate.isBefore(today) && !upcomingExamDate.isAfter(today.plusDays(days));
        }

        public int totalWrongQuestions() {
            return subject1Mock.wrongQuestionCount() + subject4Mock.wrongQuestionCount();
        }
    }

    public record Snapshot(
            Long schoolId,
            Long coachId,
            Long coachUserId,
            int periodDays,
            LocalDateTime dataAsOf,
            List<StudentPortrait> students) {

        public Snapshot {
            students = students == null ? List.of() : List.copyOf(students);
        }

        public boolean isEmpty() {
            return students.isEmpty();
        }
    }

    public static String stageChineseLabel(int stage) {
        return switch (stage) {
            case 1 -> "科目一";
            case 2 -> "科目二";
            case 3 -> "科目三";
            case 4 -> "科目四";
            case 5 -> "已结业";
            default -> "阶段" + stage;
        };
    }

    public static String subjectChineseLabel(String subjectCode) {
        if (subjectCode == null) {
            return "未知科目";
        }
        return switch (subjectCode.trim().toUpperCase()) {
            case "SUBJECT1", "1" -> "科目一";
            case "SUBJECT2", "2" -> "科目二";
            case "SUBJECT3", "3" -> "科目三";
            case "SUBJECT4", "4" -> "科目四";
            default -> subjectCode;
        };
    }

    public static String examStatusChineseLabel(String status) {
        if (status == null) {
            return "";
        }
        return switch (status.trim().toUpperCase()) {
            case "SUBMITTED" -> "已提交";
            case "APPROVED" -> "已审核待考";
            case "PASSED" -> "考试通过";
            case "FAILED" -> "考试未通过";
            case "REJECTED" -> "审核未通过";
            default -> status;
        };
    }

    private static String sanitizeName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "学员";
        }
        String clean = RoleAgentSensitiveDataPolicy.redactModelText(raw).trim();
        return clean.length() <= 64 ? clean : clean.substring(0, 64);
    }
}

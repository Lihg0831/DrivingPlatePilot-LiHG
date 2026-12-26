package com.jiakao.ydt.copilot.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 首页对话人在回路预填确认 Action Card 统一契约（#4）。
 *
 * <p>支持三类卡片：{@code SCHOOL_COMPARE}、{@code APPOINTMENT_PREFILL}、{@code SMART_DRILL_LAUNCH}。
 * 所有字段均由服务端确定性查库派生，严禁由 LLM 编造业务主键或价格。</p>
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AiActionCardVO {

    public static final String TYPE_SCHOOL_COMPARE = "SCHOOL_COMPARE";
    public static final String TYPE_APPOINTMENT_PREFILL = "APPOINTMENT_PREFILL";
    public static final String TYPE_SMART_DRILL_LAUNCH = "SMART_DRILL_LAUNCH";

    private String type;
    private String title;
    private String subtitle;

    // --- SCHOOL_COMPARE ---
    private List<SchoolOption> schools;

    // --- APPOINTMENT_PREFILL ---
    private Long schoolId;
    private String schoolName;
    private Long defaultCoachId;
    private String defaultCoachName;
    private String defaultSubjectType;
    private String suggestedTime;
    private Boolean hasConflict;
    private String conflictReason;
    private List<String> candidateSlots;
    private List<CoachOption> coaches;
    private String defaultRemark;

    // --- SMART_DRILL_LAUNCH ---
    private Integer subject;
    private String mode;
    private String chapter;
    private Integer questionCount;
    private String routePath;
    private String buttonLabel;

    public static AiActionCardVO schoolCompare(String title, String subtitle, List<SchoolOption> schools) {
        AiActionCardVO vo = new AiActionCardVO();
        vo.setType(TYPE_SCHOOL_COMPARE);
        vo.setTitle(title);
        vo.setSubtitle(subtitle);
        vo.setSchools(schools == null ? List.of() : List.copyOf(schools));
        return vo;
    }

    public static AiActionCardVO appointmentPrefill(
            String title,
            String subtitle,
            Long schoolId,
            String schoolName,
            Long defaultCoachId,
            String defaultCoachName,
            String defaultSubjectType,
            String suggestedTime,
            boolean hasConflict,
            String conflictReason,
            List<String> candidateSlots,
            List<CoachOption> coaches,
            String defaultRemark) {
        AiActionCardVO vo = new AiActionCardVO();
        vo.setType(TYPE_APPOINTMENT_PREFILL);
        vo.setTitle(title);
        vo.setSubtitle(subtitle);
        vo.setSchoolId(schoolId);
        vo.setSchoolName(schoolName);
        vo.setDefaultCoachId(defaultCoachId);
        vo.setDefaultCoachName(defaultCoachName);
        vo.setDefaultSubjectType(defaultSubjectType);
        vo.setSuggestedTime(suggestedTime);
        vo.setHasConflict(hasConflict);
        vo.setConflictReason(conflictReason);
        vo.setCandidateSlots(candidateSlots == null ? List.of() : List.copyOf(candidateSlots));
        vo.setCoaches(coaches == null ? List.of() : List.copyOf(coaches));
        vo.setDefaultRemark(defaultRemark);
        return vo;
    }

    public static AiActionCardVO smartDrillLaunch(
            String title,
            String subtitle,
            int subject,
            String mode,
            String chapter,
            int questionCount,
            String routePath,
            String buttonLabel) {
        AiActionCardVO vo = new AiActionCardVO();
        vo.setType(TYPE_SMART_DRILL_LAUNCH);
        vo.setTitle(title);
        vo.setSubtitle(subtitle);
        vo.setSubject(subject);
        vo.setMode(mode);
        vo.setChapter(chapter);
        vo.setQuestionCount(questionCount);
        vo.setRoutePath(routePath);
        vo.setButtonLabel(buttonLabel);
        return vo;
    }

    public record SchoolOption(
            Long schoolId,
            String name,
            String city,
            BigDecimal priceC1,
            BigDecimal priceC2,
            BigDecimal ratingAvg,
            Long ratingCount,
            List<String> pros,
            List<String> cons,
            String summary) {

        public SchoolOption {
            pros = List.copyOf(pros == null ? List.of() : pros);
            cons = List.copyOf(cons == null ? List.of() : cons);
            summary = summary == null ? "" : summary;
        }
    }

    public record CoachOption(
            Long coachId,
            String name,
            @JsonProperty("isBound") boolean isBound) {
    }
}

package com.jiakao.ydt.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
public class UserProfileVO {
    private Long id;
    private String username;
    private String nickname;
    private String phone;
    private String email;
    private String roleCode;
    private Long schoolId;
    private Long studentId;
    private Long coachId;
    /** 学员：学车阶段 1-4，5 已结业可评价 */
    private Integer learningStage;
    private Boolean enrolled;
    private Boolean reviewSubmitted;
    private Boolean canSubmitReview;

    // Additive profile fields (Package 2: Workspace personal profile card & dialog)
    private String avatar;
    private LocalDateTime createTime;
    private String schoolName;
    private String coachName;
    private LocalDate enrollDate;
    private String idCardMasked;
    private String coachLicenseNo;
    private String coachSpecialty;
    private String coachIntro;
    private SchoolProfileVO schoolProfile;

    @Data
    public static class SchoolProfileVO {
        private String name;
        private String shortName;
        private String city;
        private String licenseNo;
        private String address;
        private String contactName;
        private String contactPhone;
        private String contactEmail;
        private String workHours;
        private BigDecimal priceC1;
        private BigDecimal priceC2;
    }
}

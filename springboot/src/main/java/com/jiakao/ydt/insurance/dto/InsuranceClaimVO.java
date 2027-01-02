package com.jiakao.ydt.insurance.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InsuranceClaimVO {
    private Long id;
    private String claimNo;
    private Long policyId;
    private String policyNo;
    private Long studentId;
    private Long studentUserId;
    private String studentName;
    private Long failExamRegId;
    private String examSubject;
    private String examSubjectLabel;
    private LocalDate examDate;
    private Long evidenceMediaId;
    private String evidenceUrl;
    private Integer claimCents;
    private BigDecimal claimYuan;
    private String status;
    private Long reviewerUserId;
    private String reviewerNote;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

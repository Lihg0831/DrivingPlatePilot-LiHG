package com.jiakao.ydt.dto;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 驾校 162 号令实操学时策略配置请求（包 2 §4.2）。
 */
@Data
public class SchoolExamPolicyRequest {
    /** 科目二最低实操学时（留空沿用平台默认 16.0） */
    private BigDecimal minHoursSubject2;
    /** 科目三最低实操学时（留空沿用平台默认 24.0） */
    private BigDecimal minHoursSubject3;
    /** 学时未达标策略：false 仅提示 WARN（默认），true 严格拦截 BLOCK */
    private Boolean strictHoursEnforcement;
}

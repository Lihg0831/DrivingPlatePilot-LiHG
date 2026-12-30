package com.jiakao.ydt.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 驾校 162 号令实操学时策略视图（包 2 §4.2）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SchoolExamPolicyVO {
    private Long schoolId;
    private String schoolName;
    /** 驾校自定义科目二最低学时（NULL 表示沿用平台默认） */
    private BigDecimal minHoursSubject2;
    /** 驾校自定义科目三最低学时（NULL 表示沿用平台默认） */
    private BigDecimal minHoursSubject3;
    /** 当前生效的科目二最低学时 */
    private BigDecimal effectiveMinHoursSubject2;
    /** 当前生效的科目三最低学时 */
    private BigDecimal effectiveMinHoursSubject3;
    /** 平台默认科目二最低学时 */
    private BigDecimal platformDefaultMinHoursSubject2;
    /** 平台默认科目三最低学时 */
    private BigDecimal platformDefaultMinHoursSubject3;
    /** 学时未达标是否严格拦截（false=WARN 提示，true=BLOCK 阻断） */
    private boolean strictHoursEnforcement;
    /** 平台 162 号令总开关状态 */
    private boolean decree162EnforcementEnabled;
    /** 学习驾驶证明有效期（年） */
    private int permitValidityYears;
    /** 科二/科三约考次数上限 */
    private int maxPracticalAttempts;
}

package com.jiakao.ydt.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * 公安部 162 号令合规规则与默认实操学时门槛配置（包 2 §4.1）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.exam")
public class ExamPolicyProperties {

    /** 162 号令报考服务端硬守卫总开关（设为 false 时仅保留基础校验便于应急回退） */
    private boolean decree162EnforcementEnabled = true;

    /** 学习驾驶证明有效期（年，默认 3 年） */
    private int permitValidityYears = 3;

    /** 科目二/科目三约考次数上限（默认 5 次） */
    private int maxPracticalAttempts = 5;

    /** 学习驾驶证明到期一般预警提前天数（默认 90 天） */
    private int permitWarnDays = 90;

    /** 学习驾驶证明到期高危预警提前天数（默认 30 天） */
    private int permitUrgentDays = 30;

    /** 平台默认科目二最低实操学时门槛 */
    private BigDecimal defaultMinHoursSubject2 = new BigDecimal("16.0");

    /** 平台默认科目三最低实操学时门槛 */
    private BigDecimal defaultMinHoursSubject3 = new BigDecimal("24.0");
}

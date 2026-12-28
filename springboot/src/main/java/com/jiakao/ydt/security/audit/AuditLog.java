package com.jiakao.ydt.security.audit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明式操作审计注解（由 {@link AuditLogAdvisorConfig} 编程式 {@code spring-aop} 拦截，零 AspectJ 依赖）。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AuditLog {

    /** 模块分类：AUTH / SCHOOL / USER / EXAM / QUESTION / MODEL_CONFIG / REPORT / MODERATION */
    String module();

    /** 动作标识，如 SCHOOL_AUDIT_APPROVE / PASSWORD_RESET / QUESTION_DELETE */
    String action();

    /** 资源类型，如 SCHOOL / COACH / USER / QUESTION / REPORT */
    String resourceType() default "";

    /** 可选 SpEL 表达式提取资源 ID（如 "#id"、"#p0"、"#result?.id"） */
    String resourceIdSpel() default "";

    /** 可选静态中文摘要 */
    String summary() default "";

    /** 可选 SpEL 表达式动态生成摘要（非空时优先于 {@link #summary()}，落库前自动脱敏） */
    String summarySpel() default "";
}

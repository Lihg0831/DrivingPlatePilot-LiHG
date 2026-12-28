package com.jiakao.ydt.security.audit;

import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.core.Ordered;

/**
 * 编程式 {@code spring-aop} 审计切面装配（§5.2）：
 * <ul>
 *   <li>使用类路径既有的 {@link DefaultPointcutAdvisor} + {@link AnnotationMatchingPointcut}，不引入 AspectJ；</li>
 *   <li>标注 {@link BeanDefinition#ROLE_INFRASTRUCTURE} 以确保在仅启用 {@code InfrastructureAdvisorAutoProxyCreator} 时也能正常生效；</li>
 *   <li>{@code order = Ordered.LOWEST_PRECEDENCE - 100} 位于 {@code @Transactional}（默认 {@code LOWEST_PRECEDENCE}）外层、
 *       {@code @PreAuthorize} 内层，保证业务事务回滚后 {@code REQUIRES_NEW} 失败审计行仍可独立提交。</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
public class AuditLogAdvisorConfig {

    public static final int AUDIT_ADVISOR_ORDER = Ordered.LOWEST_PRECEDENCE - 100;

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    public DefaultPointcutAdvisor auditLogPointcutAdvisor(AuditLogMethodInterceptor interceptor) {
        AnnotationMatchingPointcut pointcut = new AnnotationMatchingPointcut(null, AuditLog.class, true);
        DefaultPointcutAdvisor advisor = new DefaultPointcutAdvisor(pointcut, interceptor);
        advisor.setOrder(AUDIT_ADVISOR_ORDER);
        return advisor;
    }
}

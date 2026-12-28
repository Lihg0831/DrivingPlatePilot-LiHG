package com.jiakao.ydt.security.audit;

import com.jiakao.ydt.entity.SysAuditLog;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Role;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.SimpleEvaluationContext;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基于 {@code spring-aop} {@link MethodInterceptor} 的编程式审计拦截器（零 AspectJ 依赖）。
 * 延迟通过 {@link ObjectProvider} 解析 {@link AuditLogService}，确保 {@code AuditLogService} 自身
 * 的 {@code @Transactional(REQUIRES_NEW)} 代理完整生效。
 */
@Slf4j
@Component
@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
public class AuditLogMethodInterceptor implements MethodInterceptor {

    private final ObjectProvider<AuditLogService> auditLogServiceProvider;
    private final AuditLogService directAuditLogService;
    private final ExpressionParser expressionParser = new SpelExpressionParser();
    private final ParameterNameDiscoverer parameterNameDiscoverer = new DefaultParameterNameDiscoverer();
    private final Map<String, Expression> expressionCache = new ConcurrentHashMap<>();

    @Autowired
    public AuditLogMethodInterceptor(ObjectProvider<AuditLogService> auditLogServiceProvider) {
        this.auditLogServiceProvider = auditLogServiceProvider;
        this.directAuditLogService = null;
    }

    public AuditLogMethodInterceptor(AuditLogService directAuditLogService) {
        this.auditLogServiceProvider = null;
        this.directAuditLogService = directAuditLogService;
    }

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        Class<?> targetClass = invocation.getThis() != null
                ? AopUtils.getTargetClass(invocation.getThis())
                : invocation.getMethod().getDeclaringClass();
        Method specificMethod = AopUtils.getMostSpecificMethod(invocation.getMethod(), targetClass);
        AuditLog annotation = AnnotatedElementUtils.findMergedAnnotation(specificMethod, AuditLog.class);
        if (annotation == null) {
            annotation = AnnotatedElementUtils.findMergedAnnotation(invocation.getMethod(), AuditLog.class);
        }
        if (annotation == null) {
            return invocation.proceed();
        }

        SecurityUser operatorBefore = SecurityUtils.currentUser();
        String clientIp = AuditLogService.resolveCurrentClientIp();
        Object returnValue = null;
        Throwable failure = null;
        try {
            returnValue = invocation.proceed();
            return returnValue;
        } catch (Throwable ex) {
            failure = ex;
            throw ex;
        } finally {
            recordQuietly(annotation, specificMethod, invocation.getArguments(),
                    operatorBefore, clientIp, returnValue, failure);
        }
    }

    private void recordQuietly(
            AuditLog annotation,
            Method method,
            Object[] args,
            SecurityUser operatorBefore,
            String clientIp,
            Object returnValue,
            Throwable failure) {
        try {
            AuditLogService service = resolveService();
            if (service == null) {
                return;
            }
            SecurityUser operator = operatorBefore != null ? operatorBefore : SecurityUtils.currentUser();
            EvaluationContext evalCtx = buildEvaluationContext(method, args, returnValue);

            SysAuditLog entry = new SysAuditLog();
            if (operator != null) {
                entry.setOperatorUserId(operator.getId());
                entry.setOperatorUsername(operator.getUsername());
                entry.setOperatorRole(operator.getRoleCode());
                entry.setOperatorSchoolId(operator.getSchoolId());
            }
            entry.setModule(annotation.module());
            entry.setAction(annotation.action());
            entry.setResourceType(annotation.resourceType());
            entry.setResourceId(evaluateSpelToString(annotation.resourceIdSpel(), evalCtx));

            String summary = null;
            if (!annotation.summarySpel().isBlank()) {
                summary = evaluateSpelToString(annotation.summarySpel(), evalCtx);
            }
            if (summary == null || summary.isBlank()) {
                summary = !annotation.summary().isBlank()
                        ? annotation.summary()
                        : annotation.module() + ":" + annotation.action();
            }
            entry.setSummary(summary);
            if (failure == null) {
                entry.setResult(AuditLogService.RESULT_SUCCESS);
            } else {
                entry.setResult(AuditLogService.RESULT_FAILED);
                String msg = failure.getMessage();
                entry.setErrorMessage((msg == null || msg.isBlank()) ? failure.getClass().getSimpleName() : msg);
            }
            entry.setClientIp(clientIp);
            entry.setCreateTime(LocalDateTime.now());
            service.record(entry);
        } catch (Throwable ex) {
            log.warn("audit_log_interceptor_failed module={} action={} errorType={}",
                    annotation.module(), annotation.action(), ex.getClass().getSimpleName());
        }
    }

    private AuditLogService resolveService() {
        if (directAuditLogService != null) {
            return directAuditLogService;
        }
        return auditLogServiceProvider == null ? null : auditLogServiceProvider.getIfAvailable();
    }

    private EvaluationContext buildEvaluationContext(Method method, Object[] args, Object returnValue) {
        SimpleEvaluationContext ctx = SimpleEvaluationContext.forReadOnlyDataBinding().build();
        ctx.setVariable("result", returnValue);
        if (args != null) {
            String[] paramNames = parameterNameDiscoverer.getParameterNames(method);
            for (int i = 0; i < args.length; i++) {
                ctx.setVariable("p" + i, args[i]);
                ctx.setVariable("a" + i, args[i]);
                if (paramNames != null && i < paramNames.length && paramNames[i] != null) {
                    ctx.setVariable(paramNames[i], args[i]);
                }
            }
        }
        return ctx;
    }

    private String evaluateSpelToString(String spel, EvaluationContext ctx) {
        if (spel == null || spel.isBlank()) {
            return null;
        }
        try {
            Expression expr = expressionCache.computeIfAbsent(spel, expressionParser::parseExpression);
            Object value = expr.getValue(ctx);
            return value == null ? null : String.valueOf(value);
        } catch (RuntimeException ex) {
            log.debug("audit_log_spel_eval_failed expr={} errorType={}", spel, ex.getClass().getSimpleName());
            return null;
        }
    }
}

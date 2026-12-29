package com.jiakao.ydt.security.audit;

import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysAuditLog;
import com.jiakao.ydt.mapper.SysAuditLogMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Role;
import org.springframework.core.Ordered;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AuditLogAdvisorTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void programmaticAdvisorProxiesWithoutAspectJRunsOutsideTransactionalAndRedactsSecrets() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(TestAppConfig.class)) {
            SampleAuditedService service = ctx.getBean(SampleAuditedService.class);
            SysAuditLogMapper mapper = ctx.getBean(SysAuditLogMapper.class);
            RecordingTxManager txManager = ctx.getBean(RecordingTxManager.class);
            DefaultPointcutAdvisor advisor = ctx.getBean("auditLogPointcutAdvisor", DefaultPointcutAdvisor.class);

            assertThat(AopUtils.isAopProxy(service)).isTrue();
            assertThat(advisor.getOrder()).isLessThan(Ordered.LOWEST_PRECEDENCE);

            SecurityUser admin = new SecurityUser(7L, "admin", "", Roles.ADMIN, null, true);
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(admin, null, admin.getAuthorities()));
            MockHttpServletRequest req = new MockHttpServletRequest();
            req.setRemoteAddr("127.0.0.1");
            req.addHeader("X-Forwarded-For", "198.51.100.77");
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));

            // 1) Successful call: records operator, IP, SpEL resourceId, redacted summary
            String out = service.approveSchool(42L, "审批通过 手机13812345678 密钥sk-secret999");
            assertThat(out).isEqualTo("OK-42");

            ArgumentCaptor<SysAuditLog> captor = ArgumentCaptor.forClass(SysAuditLog.class);
            verify(mapper, times(1)).insert(captor.capture());
            SysAuditLog successLog = captor.getValue();
            assertThat(successLog.getOperatorUserId()).isEqualTo(7L);
            assertThat(successLog.getOperatorUsername()).isEqualTo("admin");
            assertThat(successLog.getOperatorRole()).isEqualTo(Roles.ADMIN);
            assertThat(successLog.getModule()).isEqualTo("SCHOOL");
            assertThat(successLog.getAction()).isEqualTo("SCHOOL_AUDIT_APPROVE");
            assertThat(successLog.getResourceType()).isEqualTo("SCHOOL");
            assertThat(successLog.getResourceId()).isEqualTo("42");
            assertThat(successLog.getResult()).isEqualTo("SUCCESS");
            assertThat(successLog.getClientIp()).isEqualTo("198.51.100.77");
            assertThat(successLog.getSummary())
                    .doesNotContain("13812345678")
                    .doesNotContain("sk-secret999")
                    .contains("[已隐藏]");
            // Business TX committed BEFORE audit REQUIRES_NEW TX started
            assertThat(txManager.events).containsExactly(
                    "BEGIN:PROPAGATION_REQUIRED",
                    "COMMIT:PROPAGATION_REQUIRED",
                    "BEGIN:PROPAGATION_REQUIRES_NEW",
                    "COMMIT:PROPAGATION_REQUIRES_NEW");

            // 2) Failed call: business TX rolls back first, then FAILED audit commits in REQUIRES_NEW
            txManager.events.clear();
            reset(mapper);
            assertThatThrownBy(() -> service.failWithRollback(88L, "42010119990101123X"))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("审批冲突");

            verify(mapper, times(1)).insert(captor.capture());
            SysAuditLog failLog = captor.getValue();
            assertThat(failLog.getResourceId()).isEqualTo("88");
            assertThat(failLog.getResult()).isEqualTo("FAILED");
            assertThat(failLog.getErrorMessage())
                    .contains("审批冲突")
                    .doesNotContain("42010119990101123X")
                    .contains("[已隐藏]");
            assertThat(txManager.events).containsExactly(
                    "BEGIN:PROPAGATION_REQUIRED",
                    "ROLLBACK:PROPAGATION_REQUIRED",
                    "BEGIN:PROPAGATION_REQUIRES_NEW",
                    "COMMIT:PROPAGATION_REQUIRES_NEW");

            // 3) Audit persistence outage must never break or mask business flow
            reset(mapper);
            when(mapper.insert(any(SysAuditLog.class))).thenThrow(new RuntimeException("audit table full"));
            assertThat(service.approveSchool(99L, "正常备注")).isEqualTo("OK-99");

            // 4) Named param + record property SpEL extraction works cleanly
            reset(mapper);
            service.revokeInvite(new InviteAction(501L, "AB23CD45"));
            verify(mapper, times(1)).insert(captor.capture());
            assertThat(captor.getValue().getResourceId()).isEqualTo("501");
            assertThat(captor.getValue().getSummary()).isEqualTo("AB23CD45");

            // 5) Programmatic AuditLogService.recordEvent also runs in REQUIRES_NEW and redacts secrets
            reset(mapper);
            txManager.events.clear();
            AuditLogService auditLogService = ctx.getBean(AuditLogService.class);
            auditLogService.recordEvent("MODERATION", "CONTENT_BLOCKED", "REVIEW", "77",
                    "拦截违规词 password=abc123", false, "敏感词拦截");
            verify(mapper, times(1)).insert(captor.capture());
            assertThat(captor.getValue().getSummary()).doesNotContain("abc123").contains("[已隐藏]");
            assertThat(captor.getValue().getResult()).isEqualTo("FAILED");
            assertThat(txManager.events).containsExactly(
                    "BEGIN:PROPAGATION_REQUIRES_NEW",
                    "COMMIT:PROPAGATION_REQUIRES_NEW");
        }
    }

    record InviteAction(Long id, String code) {
    }

    @Configuration
    @EnableTransactionManagement
    @Import(AuditLogAdvisorConfig.class)
    static class TestAppConfig {

        @Bean
        RecordingTxManager transactionManager() {
            return new RecordingTxManager();
        }

        @Bean
        SysAuditLogMapper sysAuditLogMapper() {
            return mock(SysAuditLogMapper.class);
        }

        @Bean
        AuditLogService auditLogService(SysAuditLogMapper mapper) {
            return new AuditLogService(mapper);
        }

        @Bean
        @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
        AuditLogMethodInterceptor auditLogMethodInterceptor(ObjectProvider<AuditLogService> serviceProvider) {
            return new AuditLogMethodInterceptor(serviceProvider);
        }

        @Bean
        SampleAuditedService sampleAuditedService() {
            return new SampleAuditedService();
        }
    }

    static class SampleAuditedService {

        @Transactional(rollbackFor = Exception.class)
        @AuditLog(
                module = "SCHOOL",
                action = "SCHOOL_AUDIT_APPROVE",
                resourceType = "SCHOOL",
                resourceIdSpel = "#schoolId",
                summarySpel = "#remark")
        public String approveSchool(Long schoolId, String remark) {
            return "OK-" + schoolId;
        }

        @Transactional(rollbackFor = Exception.class)
        @AuditLog(
                module = "SCHOOL",
                action = "SCHOOL_AUDIT_REJECT",
                resourceType = "SCHOOL",
                resourceIdSpel = "#p0",
                summary = "驾校审核驳回")
        public void failWithRollback(Long schoolId, String leakedIdCard) {
            throw new BusinessException("审批冲突: " + leakedIdCard);
        }

        @AuditLog(
                module = "SCHOOL",
                action = "INVITE_CODE_REVOKE",
                resourceType = "INVITE_CODE",
                resourceIdSpel = "#action.id",
                summarySpel = "#action.code")
        public void revokeInvite(InviteAction action) {
        }
    }

    static class RecordingTxManager extends AbstractPlatformTransactionManager {
        final List<String> events = new ArrayList<>();

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            events.add("BEGIN:" + propName(definition.getPropagationBehavior()));
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            events.add("COMMIT:" + propName(status.getTransaction() != null ? lastProp() : 0));
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            events.add("ROLLBACK:" + propName(lastProp()));
        }

        private int lastProp() {
            for (int i = events.size() - 1; i >= 0; i--) {
                if (events.get(i).startsWith("BEGIN:")) {
                    return events.get(i).endsWith("REQUIRES_NEW")
                            ? TransactionDefinition.PROPAGATION_REQUIRES_NEW
                            : TransactionDefinition.PROPAGATION_REQUIRED;
                }
            }
            return TransactionDefinition.PROPAGATION_REQUIRED;
        }

        private String propName(int behavior) {
            return behavior == TransactionDefinition.PROPAGATION_REQUIRES_NEW
                    ? "PROPAGATION_REQUIRES_NEW"
                    : "PROPAGATION_REQUIRED";
        }
    }
}

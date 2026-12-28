package com.jiakao.ydt.security.audit;

import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.entity.SysAuditLog;
import com.jiakao.ydt.mapper.SysAuditLogMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;

/**
 * 通用操作审计落库服务（独立 {@code REQUIRES_NEW} 事务 + 敏感信息脱敏 + 异常不反拖业务）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditLogService {

    public static final String RESULT_SUCCESS = "SUCCESS";
    public static final String RESULT_FAILED = "FAILED";

    private static final int MAX_MODULE_LEN = 32;
    private static final int MAX_ACTION_LEN = 64;
    private static final int MAX_RESOURCE_TYPE_LEN = 32;
    private static final int MAX_RESOURCE_ID_LEN = 64;
    private static final int MAX_SUMMARY_LEN = 512;
    private static final int MAX_ERROR_LEN = 255;
    private static final int MAX_IP_LEN = 64;
    private static final int MAX_USERNAME_LEN = 64;
    private static final int MAX_ROLE_LEN = 32;

    private final SysAuditLogMapper auditLogMapper;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(SysAuditLog entry) {
        persistSafely(entry);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordEvent(
            String module,
            String action,
            String resourceType,
            String resourceId,
            String summary,
            boolean success,
            String errorMessage) {
        SysAuditLog entry = new SysAuditLog();
        SecurityUser operator = SecurityUtils.currentUser();
        if (operator != null) {
            entry.setOperatorUserId(operator.getId());
            entry.setOperatorUsername(operator.getUsername());
            entry.setOperatorRole(operator.getRoleCode());
            entry.setOperatorSchoolId(operator.getSchoolId());
        }
        entry.setModule(module);
        entry.setAction(action);
        entry.setResourceType(resourceType);
        entry.setResourceId(resourceId);
        entry.setSummary(summary);
        entry.setResult(success ? RESULT_SUCCESS : RESULT_FAILED);
        entry.setErrorMessage(errorMessage);
        entry.setClientIp(resolveCurrentClientIp());
        entry.setCreateTime(LocalDateTime.now());
        persistSafely(entry);
    }

    public static String resolveCurrentClientIp() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servletAttrs) {
            HttpServletRequest request = servletAttrs.getRequest();
            if (request != null) {
                return ChatIdentityResolver.extractClientIp(request);
            }
        }
        return null;
    }

    private void persistSafely(SysAuditLog entry) {
        if (entry == null) {
            return;
        }
        try {
            sanitize(entry);
            auditLogMapper.insert(entry);
        } catch (Throwable ex) {
            log.warn("audit_log_persist_failed module={} action={} errorType={}",
                    entry.getModule(), entry.getAction(), ex.getClass().getSimpleName());
        }
    }

    private static void sanitize(SysAuditLog entry) {
        entry.setOperatorUsername(truncate(entry.getOperatorUsername(), MAX_USERNAME_LEN));
        entry.setOperatorRole(truncate(entry.getOperatorRole(), MAX_ROLE_LEN));
        entry.setModule(truncate(nonBlankOr(entry.getModule(), "SYSTEM"), MAX_MODULE_LEN));
        entry.setAction(truncate(nonBlankOr(entry.getAction(), "UNKNOWN"), MAX_ACTION_LEN));
        entry.setResourceType(truncate(blankToNull(entry.getResourceType()), MAX_RESOURCE_TYPE_LEN));
        entry.setResourceId(truncate(redactNullable(entry.getResourceId()), MAX_RESOURCE_ID_LEN));
        entry.setSummary(truncate(redactNullable(entry.getSummary()), MAX_SUMMARY_LEN));
        entry.setResult(RESULT_FAILED.equalsIgnoreCase(entry.getResult()) ? RESULT_FAILED : RESULT_SUCCESS);
        entry.setErrorMessage(truncate(redactNullable(entry.getErrorMessage()), MAX_ERROR_LEN));
        entry.setClientIp(truncate(blankToNull(entry.getClientIp()), MAX_IP_LEN));
        if (entry.getCreateTime() == null) {
            entry.setCreateTime(LocalDateTime.now());
        }
    }

    private static String redactNullable(String text) {
        String clean = blankToNull(text);
        if (clean == null) {
            return null;
        }
        return RoleAgentSensitiveDataPolicy.redactModelText(clean);
    }

    private static String nonBlankOr(String value, String fallback) {
        String clean = blankToNull(value);
        return clean == null ? fallback : clean;
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String truncate(String value, int maxLen) {
        if (value == null || value.length() <= maxLen) {
            return value;
        }
        return value.substring(0, maxLen);
    }
}

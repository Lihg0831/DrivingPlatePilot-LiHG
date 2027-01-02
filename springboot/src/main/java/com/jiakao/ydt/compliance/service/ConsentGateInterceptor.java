package com.jiakao.ydt.compliance.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.compliance.config.ComplianceProperties;
import com.jiakao.ydt.observability.ApiEnvelopeMetricsFilter;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * PIPL 合规门禁拦截器（FEAT-04 / ADR-0002）：
 * 仅拦截已登录用户的受保护写请求（POST/PUT/PATCH/DELETE），放行认证、合规、沙箱、支付回调、游客咨询等白名单；
 * 若存在未同意的最新重大版本协议，返回 HTTP 200 + {@code R.fail(40301, ...)} 触发前端明示同意弹窗。
 */
@Component
public class ConsentGateInterceptor implements HandlerInterceptor {

    public static final int CONSENT_REQUIRED_CODE = 40301;
    public static final String CONSENT_REQUIRED_MSG = "请先阅读并同意最新隐私政策与服务协议";

    private static final Set<String> WRITE_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    private static final List<String> ALLOWLIST_PATTERNS = List.of(
            "/auth/**",
            "/compliance/**",
            "/sandbox/**",
            "/payments/alipay/notify",
            "/payments/mock-cashier/**",
            "/ws/chat",
            "/ws/chat/**",
            "/chat/guest/**",
            "/files/upload/onboarding",
            "/ocr/recognize"
    );

    private final ConsentService consentService;
    private final ComplianceProperties complianceProperties;
    private final ObjectMapper objectMapper;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    @Autowired
    public ConsentGateInterceptor(
            ConsentService consentService,
            ComplianceProperties complianceProperties,
            ObjectMapper objectMapper) {
        this.consentService = Objects.requireNonNull(consentService, "consentService");
        this.complianceProperties = complianceProperties == null ? new ComplianceProperties() : complianceProperties;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    @Override
    public boolean preHandle(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull Object handler) throws Exception {
        if (!complianceProperties.isEnforceConsentGate()) {
            return true;
        }
        String method = request.getMethod();
        if (method == null || !WRITE_METHODS.contains(method.toUpperCase(Locale.ROOT))) {
            return true;
        }
        SecurityUser currentUser = SecurityUtils.currentUser();
        if (currentUser == null || currentUser.getId() == null) {
            return true;
        }

        String normalizedPath = normalizeRequestPath(request);
        if (isAllowlisted(normalizedPath)) {
            return true;
        }

        if (!consentService.hasPendingMajorConsent(currentUser.getId())) {
            return true;
        }

        request.setAttribute(ApiEnvelopeMetricsFilter.ATTR_R_CODE, CONSENT_REQUIRED_CODE);
        response.setStatus(HttpServletResponse.SC_OK);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(
                R.fail(CONSENT_REQUIRED_CODE, CONSENT_REQUIRED_MSG)));
        return false;
    }

    boolean isAllowlisted(String normalizedPath) {
        if (normalizedPath == null || normalizedPath.isBlank()) {
            return false;
        }
        for (String pattern : ALLOWLIST_PATTERNS) {
            if (pathMatcher.match(pattern, normalizedPath)) {
                return true;
            }
        }
        return false;
    }

    static String normalizeRequestPath(HttpServletRequest request) {
        String path = request.getServletPath();
        if (path == null || path.isEmpty()) {
            path = request.getRequestURI();
        }
        if (path == null) {
            return "/";
        }
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isEmpty() && path.startsWith(ctx)) {
            path = path.substring(ctx.length());
        }
        if (path.startsWith("/api/")) {
            path = path.substring(4);
        } else if ("/api".equals(path)) {
            path = "/";
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        return path;
    }
}

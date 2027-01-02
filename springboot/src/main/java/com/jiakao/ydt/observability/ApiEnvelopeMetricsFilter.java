package com.jiakao.ydt.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * 基于 ADR-0002 {@code R.code}（零响应体缓冲）记录 API 响应量与延迟指标。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class ApiEnvelopeMetricsFilter extends OncePerRequestFilter {

    public static final String ATTR_R_CODE = "ydt.r.code";

    @Nullable
    private final MeterRegistry meterRegistry;

    @Autowired
    public ApiEnvelopeMetricsFilter(ObjectProvider<MeterRegistry> registryProvider) {
        this(registryProvider == null ? null : registryProvider.getIfAvailable());
    }

    public ApiEnvelopeMetricsFilter(@Nullable MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String path = relativePath(request);
        return path.startsWith("/actuator")
                || path.startsWith("/v3/api-docs")
                || path.startsWith("/swagger-ui")
                || path.startsWith("/ws/");
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {
        long startNanos = System.nanoTime();
        try {
            filterChain.doFilter(request, response);
        } finally {
            recordMetricsSafely(request, response, System.nanoTime() - startNanos);
        }
    }

    private void recordMetricsSafely(HttpServletRequest request, HttpServletResponse response, long durationNanos) {
        if (meterRegistry == null || isAsyncStarted(request)) {
            return;
        }
        String contentType = response.getContentType();
        if (contentType != null && contentType.toLowerCase().startsWith(MediaType.TEXT_EVENT_STREAM_VALUE)) {
            return;
        }
        try {
            Integer rCode = resolveRCode(request, response);
            if (rCode == null) {
                return;
            }
            String uri = resolvePatternUri(request);
            String method = request.getMethod() == null ? "UNKNOWN" : request.getMethod();
            String outcome = classifyOutcome(rCode);
            String rCodeTag = String.valueOf(rCode);

            Counter.builder("ydt.api.responses")
                    .description("ADR-0002 R.code classified API responses")
                    .tags("uri", uri, "method", method, "r_code", rCodeTag, "outcome", outcome)
                    .register(meterRegistry)
                    .increment();

            Timer.builder("ydt.api.latency")
                    .description("API request latency classified by R.code")
                    .tags("uri", uri, "method", method, "r_code", rCodeTag, "outcome", outcome)
                    .register(meterRegistry)
                    .record(Math.max(0L, durationNanos), TimeUnit.NANOSECONDS);
        } catch (RuntimeException ignored) {
            // Metrics must never break business responses.
        }
    }

    @Nullable
    private static Integer resolveRCode(HttpServletRequest request, HttpServletResponse response) {
        Object attr = request.getAttribute(ATTR_R_CODE);
        if (attr instanceof Number num) {
            return num.intValue();
        }
        int status = response.getStatus();
        if (status >= 400) {
            return status;
        }
        return null;
    }

    private static String resolvePatternUri(HttpServletRequest request) {
        Object attr = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (attr instanceof String pattern && !pattern.isBlank()) {
            return pattern;
        }
        return "UNKNOWN";
    }

    private static String classifyOutcome(int rCode) {
        if (rCode == 0) {
            return "SUCCESS";
        }
        if (rCode >= 500 || rCode < 0) {
            return "SERVER_ERROR";
        }
        return "CLIENT_ERROR";
    }

    private static String relativePath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null) {
            return "";
        }
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isBlank() && uri.startsWith(ctx)) {
            return uri.substring(ctx.length());
        }
        return uri;
    }
}

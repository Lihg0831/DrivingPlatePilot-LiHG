package com.jiakao.ydt.ai;

import com.jiakao.ydt.observability.TraceMdcSupport;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Adds correlation to AI request logs without copying request bodies into logs.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class AiRequestContextFilter extends OncePerRequestFilter {

    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    public static final String REQUEST_ID_KEY = "ai.requestId";
    private static final Logger log = LoggerFactory.getLogger(AiRequestContextFilter.class);
    private static final Pattern SAFE_REQUEST_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = aiPath(request);
        return !("/ai".equals(path) || path.startsWith("/ai/"));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String requestId = requestId(request.getHeader(REQUEST_ID_HEADER));
        String previous = MDC.get(REQUEST_ID_KEY);
        long started = System.nanoTime();
        MDC.put(REQUEST_ID_KEY, requestId);
        response.setHeader(REQUEST_ID_HEADER, requestId);
        String path = aiPath(request);
        String traceId = TraceMdcSupport.currentTraceId();
        log.info("ai_request_start requestId={} traceId={} method={} route={}",
                requestId, traceId == null ? "-" : traceId, request.getMethod(), path);
        try {
            filterChain.doFilter(request, response);
        } finally {
            long durationMillis = (System.nanoTime() - started) / 1_000_000L;
            log.info("ai_request_end requestId={} traceId={} route={} status={} durationMs={}",
                    requestId, traceId == null ? "-" : traceId, path, response.getStatus(), durationMillis);
            if (previous == null) {
                MDC.remove(REQUEST_ID_KEY);
            } else {
                MDC.put(REQUEST_ID_KEY, previous);
            }
        }
    }

    private String requestId(String candidate) {
        return candidate != null && SAFE_REQUEST_ID.matcher(candidate).matches()
                ? candidate
                : UUID.randomUUID().toString();
    }

    private String aiPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isBlank() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }
}

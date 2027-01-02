package com.jiakao.ydt.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 最高优先级请求链路追踪过滤器：解析或生成 {@code traceId}，写入 SLF4J MDC 与响应头 {@code X-Trace-Id}。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceContextFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {
        String previous = MDC.get(TraceMdcSupport.TRACE_ID_KEY);
        String traceId = TraceMdcSupport.resolveOrCreateTraceId(
                request.getHeader(TraceMdcSupport.TRACE_ID_HEADER));
        MDC.put(TraceMdcSupport.TRACE_ID_KEY, traceId);
        response.setHeader(TraceMdcSupport.TRACE_ID_HEADER, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            if (previous == null) {
                MDC.remove(TraceMdcSupport.TRACE_ID_KEY);
            } else {
                MDC.put(TraceMdcSupport.TRACE_ID_KEY, previous);
            }
        }
    }
}

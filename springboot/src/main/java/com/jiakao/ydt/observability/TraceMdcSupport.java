package com.jiakao.ydt.observability;

import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * 全链路 {@code traceId} 生成、校验与跨线程（{@code @Async} / 自定义线程池 / SSE）MDC 透传工具。
 */
public final class TraceMdcSupport {

    public static final String TRACE_ID_KEY = "traceId";
    public static final String TRACE_ID_HEADER = "X-Trace-Id";
    private static final Pattern SAFE_TRACE_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{7,63}");

    private TraceMdcSupport() {
    }

    public static String resolveOrCreateTraceId(String candidate) {
        if (candidate != null) {
            String trimmed = candidate.trim();
            if (SAFE_TRACE_ID.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        return newTraceId();
    }

    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    public static String currentTraceId() {
        String value = MDC.get(TRACE_ID_KEY);
        return (value == null || value.isBlank()) ? null : value;
    }

    public static String getOrCreateTraceId() {
        String current = currentTraceId();
        return current != null ? current : newTraceId();
    }

    public static Runnable wrap(Runnable task) {
        Objects.requireNonNull(task, "task");
        Map<String, String> captured = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            applyMdc(captured);
            try {
                task.run();
            } finally {
                applyMdc(previous);
            }
        };
    }

    public static <V> Callable<V> wrapCallable(Callable<V> task) {
        Objects.requireNonNull(task, "task");
        Map<String, String> captured = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            applyMdc(captured);
            try {
                return task.call();
            } finally {
                applyMdc(previous);
            }
        };
    }

    public static <T> Supplier<T> wrapSupplier(Supplier<T> supplier) {
        Objects.requireNonNull(supplier, "supplier");
        Map<String, String> captured = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            applyMdc(captured);
            try {
                return supplier.get();
            } finally {
                applyMdc(previous);
            }
        };
    }

    public static TaskDecorator taskDecorator() {
        return TraceMdcSupport::wrap;
    }

    public static void applyMdc(Map<String, String> contextMap) {
        if (contextMap == null || contextMap.isEmpty()) {
            MDC.clear();
        } else {
            MDC.setContextMap(contextMap);
        }
    }
}

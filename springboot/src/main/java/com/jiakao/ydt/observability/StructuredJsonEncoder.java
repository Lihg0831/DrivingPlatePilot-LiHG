package com.jiakao.ydt.observability;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.encoder.EncoderBase;
import com.jiakao.ydt.agent.role.security.RoleAgentSensitiveDataPolicy;
import com.jiakao.ydt.ai.AiRequestContextFilter;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * 零 Janino 单行结构化 JSON 日志编码器，内置敏感信息脱敏兜底。
 */
public class StructuredJsonEncoder extends EncoderBase<ILoggingEvent> {

    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TS_FORMATTER = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private String appName = "jiakao-ydt-server";

    public StructuredJsonEncoder() {
    }

    public StructuredJsonEncoder(String appName) {
        if (appName != null && !appName.isBlank()) {
            this.appName = appName.trim();
        }
    }

    public String getAppName() {
        return appName;
    }

    public void setAppName(String appName) {
        if (appName != null && !appName.isBlank()) {
            this.appName = appName.trim();
        }
    }

    @Override
    public byte[] headerBytes() {
        return null;
    }

    @Override
    public byte[] encode(ILoggingEvent event) {
        if (event == null) {
            return new byte[0];
        }
        StringBuilder sb = new StringBuilder(256);
        String ts = TS_FORMATTER.format(Instant.ofEpochMilli(event.getTimeStamp()).atZone(SHANGHAI_ZONE));
        String level = event.getLevel() == null ? "INFO" : event.getLevel().toString();
        String logger = event.getLoggerName() == null ? "" : event.getLoggerName();
        String thread = event.getThreadName() == null ? "" : event.getThreadName();
        Map<String, String> mdc = event.getMDCPropertyMap();
        String traceId = mdc == null ? null : mdc.get(TraceMdcSupport.TRACE_ID_KEY);
        String requestId = mdc == null ? null : mdc.get(AiRequestContextFilter.REQUEST_ID_KEY);
        String message = RoleAgentSensitiveDataPolicy.redactModelText(
                event.getFormattedMessage() == null ? "" : event.getFormattedMessage());

        sb.append('{');
        appendJsonField(sb, "ts", ts, true);
        appendJsonField(sb, "level", level, false);
        appendJsonField(sb, "logger", logger, false);
        appendJsonField(sb, "thread", thread, false);
        appendJsonField(sb, "app", appName, false);
        appendJsonField(sb, "traceId", traceId == null ? "" : traceId, false);
        if (requestId != null && !requestId.isBlank()) {
            appendJsonField(sb, "requestId", requestId, false);
        }
        appendJsonField(sb, "message", message, false);

        IThrowableProxy throwableProxy = event.getThrowableProxy();
        if (throwableProxy != null) {
            String exText = RoleAgentSensitiveDataPolicy.redactModelText(
                    ThrowableProxyUtil.asString(throwableProxy));
            appendJsonField(sb, "exception", exText, false);
        }
        sb.append("}\n");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public byte[] footerBytes() {
        return null;
    }

    private static void appendJsonField(StringBuilder sb, String key, String value, boolean first) {
        if (!first) {
            sb.append(',');
        }
        sb.append('"');
        appendEscaped(sb, key);
        sb.append("\":\"");
        appendEscaped(sb, value == null ? "" : value);
        sb.append('"');
    }

    private static void appendEscaped(StringBuilder sb, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
    }
}

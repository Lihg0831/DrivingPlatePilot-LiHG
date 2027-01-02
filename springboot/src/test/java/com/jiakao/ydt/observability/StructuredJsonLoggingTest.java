package com.jiakao.ydt.observability;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.OutputStreamAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.config.SensitiveDataLogbackFilter;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class StructuredJsonLoggingTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void encoderOutputsSingleLineRedactedJsonWithTraceIdAndException() throws Exception {
        LoggerContext context = new LoggerContext();
        LogbackMDCAdapter mdcAdapter = new LogbackMDCAdapter();
        context.setMDCAdapter(mdcAdapter);
        StructuredJsonEncoder encoder = new StructuredJsonEncoder("jiakao-ydt-test");
        encoder.setContext(context);
        encoder.start();

        Logger logger = context.getLogger("com.jiakao.ydt.service.TestService");
        mdcAdapter.put(TraceMdcSupport.TRACE_ID_KEY, "trace-json-001");
        try {
            RuntimeException failure = new RuntimeException("upstream failed sk-secret123456");
            LoggingEvent event = new LoggingEvent(
                    Logger.FQCN,
                    logger,
                    Level.ERROR,
                    "用户手机号 13800138000 登录失败",
                    failure,
                    null);

            byte[] encoded = encoder.encode(event);
            String line = new String(encoded, StandardCharsets.UTF_8);
            assertThat(line).endsWith("\n");
            String trimmed = line.substring(0, line.length() - 1);
            assertThat(trimmed).doesNotContain("\n").doesNotContain("\r");

            JsonNode json = objectMapper.readTree(trimmed);
            assertThat(json.path("level").asText()).isEqualTo("ERROR");
            assertThat(json.path("app").asText()).isEqualTo("jiakao-ydt-test");
            assertThat(json.path("traceId").asText()).isEqualTo("trace-json-001");
            assertThat(json.path("message").asText()).contains("[已隐藏]").doesNotContain("13800138000");
            assertThat(json.path("exception").asText()).contains("[已隐藏]").doesNotContain("sk-secret123456");
        } finally {
            mdcAdapter.clear();
            encoder.stop();
        }
    }

    @Test
    void customizerSwitchesConsoleAndFileEncodersWhilePreservingSensitiveDataGate() throws Exception {
        LoggerContext context = new LoggerContext();
        LogbackMDCAdapter mdcAdapter = new LogbackMDCAdapter();
        context.setMDCAdapter(mdcAdapter);
        JoranConfigurator configurator = new JoranConfigurator();
        configurator.setContext(context);
        try (InputStream in = getClass().getResourceAsStream("/logback-spring.xml")) {
            assertThat(in).isNotNull();
            configurator.doConfigure(in);
        }

        StructuredJsonLoggingCustomizer.applyJsonEncoder(context, "jiakao-ydt-server");

        Logger root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        Appender<ILoggingEvent> console = root.getAppender("CONSOLE");
        assertThat(console).isInstanceOf(OutputStreamAppender.class);
        assertThat(((OutputStreamAppender<ILoggingEvent>) console).getEncoder())
                .isInstanceOf(StructuredJsonEncoder.class);

        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        ((OutputStreamAppender<ILoggingEvent>) console).setOutputStream(captured);

        mdcAdapter.put(TraceMdcSupport.TRACE_ID_KEY, "trace-customizer-77");
        try {
            root.info("hello structured logging");
        } finally {
            mdcAdapter.clear();
        }
        String output = captured.toString(StandardCharsets.UTF_8).trim();
        JsonNode json = objectMapper.readTree(output);
        assertThat(json.path("traceId").asText()).isEqualTo("trace-customizer-77");
        assertThat(json.path("message").asText()).isEqualTo("hello structured logging");

        assertThat(context.getTurboFilterList())
                .anySatisfy(filter -> assertThat(filter).isInstanceOf(SensitiveDataLogbackFilter.class));
        context.stop();
    }
}

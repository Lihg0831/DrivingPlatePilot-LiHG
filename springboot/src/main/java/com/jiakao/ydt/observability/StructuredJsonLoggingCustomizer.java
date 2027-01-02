package com.jiakao.ydt.observability;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.OutputStreamAppender;
import ch.qos.logback.core.encoder.Encoder;
import jakarta.annotation.PostConstruct;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Iterator;

/**
 * 运行期按 {@code app.observability.json-logging-enabled} 开关将 Boot {@code CONSOLE}/{@code FILE}
 * appender 切换为 {@link StructuredJsonEncoder}，不破坏 {@code logback-spring.xml} 对 {@code base.xml} 的保留契约。
 */
@Component
public class StructuredJsonLoggingCustomizer {

    private final ObservabilityProperties properties;
    private final String appName;

    @Autowired
    public StructuredJsonLoggingCustomizer(
            ObservabilityProperties properties,
            @Value("${spring.application.name:jiakao-ydt-server}") String appName) {
        this.properties = properties;
        this.appName = appName;
    }

    @PostConstruct
    public void configureIfEnabled() {
        if (properties != null && properties.isJsonLoggingEnabled()) {
            applyJsonEncoder(LoggerFactory.getILoggerFactory(), appName);
        }
    }

    public static void applyJsonEncoder(ILoggerFactory factory, String appName) {
        if (!(factory instanceof LoggerContext context)) {
            return;
        }
        Logger root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        if (root == null) {
            return;
        }
        Iterator<Appender<ILoggingEvent>> it = root.iteratorForAppenders();
        while (it.hasNext()) {
            Appender<ILoggingEvent> appender = it.next();
            if (appender instanceof OutputStreamAppender<ILoggingEvent> streamAppender) {
                Encoder<ILoggingEvent> current = streamAppender.getEncoder();
                if (current instanceof StructuredJsonEncoder) {
                    continue;
                }
                StructuredJsonEncoder jsonEncoder = new StructuredJsonEncoder(appName);
                jsonEncoder.setContext(context);
                jsonEncoder.start();
                streamAppender.setEncoder(jsonEncoder);
                if (current != null && current.isStarted()) {
                    current.stop();
                }
            }
        }
    }
}

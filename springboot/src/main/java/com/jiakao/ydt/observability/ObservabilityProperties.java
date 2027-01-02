package com.jiakao.ydt.observability;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 可观测性与 API 文档开关配置（SPEC-S6 §4.3 / §5）。
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "app.observability")
public class ObservabilityProperties {

    private boolean jsonLoggingEnabled = false;
    private boolean prometheusPublic = false;
    private boolean openapiPublic = false;
}

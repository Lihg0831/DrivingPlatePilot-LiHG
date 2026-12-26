package com.jiakao.ydt.copilot.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Feature switch for homepage AI human-in-the-loop Action Cards (#4).
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "ai.copilot.actions")
public class CopilotActionProperties {

    private boolean enabled = true;
}

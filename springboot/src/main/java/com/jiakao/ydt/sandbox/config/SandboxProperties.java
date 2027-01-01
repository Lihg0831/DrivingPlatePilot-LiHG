package com.jiakao.ydt.sandbox.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * {@code dev/demo} 沙箱配置属性，受 {@code @Profile({"dev", "demo"})} 与 {@code app.sandbox.enabled=true} 双重隔离。
 */
@Getter
@Setter
@Configuration
@Profile({"dev", "demo"})
@ConditionalOnProperty(prefix = "app.sandbox", name = "enabled", havingValue = "true", matchIfMissing = false)
@ConfigurationProperties(prefix = "app.sandbox")
public class SandboxProperties {

    private boolean enabled = false;
    private String demoPassword = "DemoUser@2027";
}

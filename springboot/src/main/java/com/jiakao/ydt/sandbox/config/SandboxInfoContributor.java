package com.jiakao.ydt.sandbox.config;

import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 仅在 {@code dev/demo} 沙箱激活时向 {@code /actuator/info} 暴露 {@code sandbox.enabled=true}，
 * 供前端开发环境探活；生产环境完全不注册此 Bean。
 */
@Component
@Profile({"dev", "demo"})
@ConditionalOnProperty(prefix = "app.sandbox", name = "enabled", havingValue = "true", matchIfMissing = false)
public class SandboxInfoContributor implements InfoContributor {

    @Override
    public void contribute(Info.Builder builder) {
        builder.withDetail("sandbox", Map.of(
                "enabled", true,
                "roles", List.of("GUEST", "STUDENT", "COACH", "SCHOOL", "ADMIN")
        ));
    }
}

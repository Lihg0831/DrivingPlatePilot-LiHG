package com.jiakao.ydt.ai;

import com.jiakao.ydt.config.AiRateLimitProperties;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

class AiRequestGuardSpringConstructionTest {

    @Test
    void springCanConstructTheGuardFromRuntimeProperties() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(AiRateLimitProperties.class, AiRateLimitProperties::new);
            context.register(AiRequestGuard.class);

            context.refresh();

            assertThat(context.getBean(AiRequestGuard.class)).isNotNull();
        }
    }
}

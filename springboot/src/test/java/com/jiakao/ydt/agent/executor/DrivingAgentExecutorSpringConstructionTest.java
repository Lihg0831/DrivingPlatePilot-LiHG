package com.jiakao.ydt.agent.executor;

import com.jiakao.ydt.agent.tool.DrivingAgentToolRegistry;
import com.jiakao.ydt.config.AiAgentProperties;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DrivingAgentExecutorSpringConstructionTest {

    @Test
    void springCanConstructTheExecutorFromRuntimeProperties() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(DrivingAgentToolRegistry.class,
                    () -> new DrivingAgentToolRegistry(List.of()));
            context.registerBean(AiAgentProperties.class, AiAgentProperties::new);
            context.register(DrivingAgentExecutor.class);

            context.refresh();

            assertThat(context.getBean(DrivingAgentExecutor.class)).isNotNull();
        }
    }
}

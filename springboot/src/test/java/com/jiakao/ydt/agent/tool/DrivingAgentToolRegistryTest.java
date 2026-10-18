package com.jiakao.ydt.agent.tool;

import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.agent.model.DrivingAgentStep;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DrivingAgentToolRegistryTest {

    @Test
    void rejectsUnknownToolsAndUserIdOverrideInputs() {
        DrivingAgentTool sample = new DrivingAgentTool() {
            @Override
            public String name() {
                return "SAMPLE";
            }

            @Override
            public Object execute(DrivingAgentToolContext context) {
                return "ok";
            }
        };
        DrivingAgentToolRegistry registry = new DrivingAgentToolRegistry(List.of(sample));
        DrivingAgentToolContext context = new DrivingAgentToolContext(
                new SecurityUser(501L, "student", "", "STUDENT", null, true),
                new DrivingAgentRequest(1, 30, "复习", 3), Map.of());

        assertThatThrownBy(() -> registry.execute(
                new DrivingAgentStep("UNKNOWN", Map.of()), context))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未知 Tool");
        assertThatThrownBy(() -> registry.execute(
                new DrivingAgentStep("SAMPLE", Map.of("userId", 502L)), context))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("userId");
    }
}

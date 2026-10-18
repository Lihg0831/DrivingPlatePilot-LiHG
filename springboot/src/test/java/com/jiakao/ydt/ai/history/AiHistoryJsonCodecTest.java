package com.jiakao.ydt.ai.history;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiHistoryJsonCodecTest {

    private final AiHistoryJsonCodec codec = new AiHistoryJsonCodec(new ObjectMapper());

    @Test
    void writesAndReadsStructuredJson() {
        String json = codec.writeSources(Map.of("questionId", 7L));

        assertThat(codec.readTree(json, "AI 来源").path("questionId").asLong()).isEqualTo(7L);
    }

    @Test
    void rejectsOversizedAgentRequests() {
        assertThatThrownBy(() -> codec.writeAgentRequest(Map.of("goal", "x".repeat(40_000))))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Agent 请求超过存储上限");
    }

    @Test
    void returnsControlledErrorForDamagedJson() {
        assertThatThrownBy(() -> codec.readTree("{bad", "Agent 历史记录"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Agent 历史记录无法解析");
    }
}

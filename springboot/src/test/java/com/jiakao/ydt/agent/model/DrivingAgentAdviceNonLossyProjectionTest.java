package com.jiakao.ydt.agent.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-02A FR-2A-08 / §11 / AC-2A-12:
 * Verifies DrivingAgentResponse does not hard-truncate advice at 160 code points
 * and explicitly exposes adviceTruncated=false while remaining backwards compatible.
 */
class DrivingAgentAdviceNonLossyProjectionTest {

    @Test
    void preservesFullAdviceWithoutLossy160CodePointTruncationAndMarksAdviceTruncatedFalse() {
        String longDelivery = "## 学习诊断\n" + "建议重点复习交通标志与高速公路安全行车规则，结合最近模拟考试表现逐章巩固。".repeat(8);
        assertThat(longDelivery.codePointCount(0, longDelivery.length())).isGreaterThan(200);

        DrivingAgentResponse response = new DrivingAgentResponse(
                1, longDelivery, false, false, null, null, List.of(), List.of(), 1, "HIT");
        response.attachDelivery(longDelivery, longDelivery, false);

        assertThat(response.getAdvice()).isEqualTo(longDelivery);
        assertThat(response.getAdvice().codePointCount(0, response.getAdvice().length())).isGreaterThan(200);
        assertThat(response.isAdviceTruncated()).isFalse();
    }
}

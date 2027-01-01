package com.jiakao.ydt.agent.golden;

import java.util.List;
import java.util.Map;

/**
 * 黄金评测集单条输入用例（对应 {@code cases.jsonl} 的一行）。
 */
public record GoldenCase(
        String id,
        String role,
        String category,
        String scenario,
        Actor actor,
        Map<String, Object> input,
        Map<String, Object> rawPayload,
        List<String> tags) {

    public GoldenCase {
        input = input == null ? Map.of() : Map.copyOf(input);
        rawPayload = rawPayload == null ? Map.of() : Map.copyOf(rawPayload);
        tags = tags == null ? List.of() : List.copyOf(tags);
    }

    public record Actor(
            Long userId,
            String actualRoleCode,
            Long schoolId,
            Long coachId,
            boolean enabled,
            String datasetProfile) {
    }
}

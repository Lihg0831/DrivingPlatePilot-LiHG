package com.jiakao.ydt.examai.dto;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Summary plan attached to {@code MockStartResponse} when {@code mode=SMART_DRILL}.
 */
public record SmartDrillPlanVO(
        String strategyLabel,
        List<String> focusChapters,
        boolean vectorEngineUsed,
        Map<String, Integer> bucketCounts
) {
    public SmartDrillPlanVO {
        strategyLabel = strategyLabel == null ? "" : strategyLabel;
        focusChapters = focusChapters == null ? List.of() : List.copyOf(focusChapters);
        bucketCounts = bucketCounts == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(bucketCounts));
    }
}

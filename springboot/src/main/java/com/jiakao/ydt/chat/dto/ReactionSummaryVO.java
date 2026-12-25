package com.jiakao.ydt.chat.dto;

import java.util.List;

public record ReactionSummaryVO(
        String emoji,
        int count,
        boolean reactedByMe,
        List<String> sampleNames
) {
}

package com.jiakao.ydt.dto.aihistory;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDateTime;

public record AiMessageView(
        Long id,
        String role,
        String content,
        String model,
        JsonNode sources,
        LocalDateTime createTime) {
}

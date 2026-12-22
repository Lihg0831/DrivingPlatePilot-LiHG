package com.jiakao.ydt.dto.aihistory;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.List;

public record AiMessageView(
        Long id,
        String role,
        String content,
        String model,
        JsonNode sources,
        LocalDateTime createTime,
        List<String> dataSources,
        List<String> suggestions) {

    public AiMessageView {
        dataSources = List.copyOf(dataSources == null ? List.of() : dataSources);
        suggestions = List.copyOf(suggestions == null ? List.of() : suggestions);
    }

    /** Backwards-compatible 6-arg constructor for callers predating V20261221 metadata columns. */
    public AiMessageView(
            Long id,
            String role,
            String content,
            String model,
            JsonNode sources,
            LocalDateTime createTime) {
        this(id, role, content, model, sources, createTime, List.of(), List.of());
    }
}

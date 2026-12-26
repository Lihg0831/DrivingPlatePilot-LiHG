package com.jiakao.ydt.dto.aihistory;

import com.fasterxml.jackson.databind.JsonNode;
import com.jiakao.ydt.copilot.dto.AiActionCardVO;
import com.jiakao.ydt.dto.AiReviewTrendVO;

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
        List<String> suggestions,
        List<AiReviewTrendVO> charts,
        List<AiActionCardVO> actionCards) {

    public AiMessageView {
        dataSources = List.copyOf(dataSources == null ? List.of() : dataSources);
        suggestions = List.copyOf(suggestions == null ? List.of() : suggestions);
        charts = List.copyOf(charts == null ? List.of() : charts);
        actionCards = List.copyOf(actionCards == null ? List.of() : actionCards);
    }

    /** Backwards-compatible 9-arg constructor for callers without action card payloads. */
    public AiMessageView(
            Long id,
            String role,
            String content,
            String model,
            JsonNode sources,
            LocalDateTime createTime,
            List<String> dataSources,
            List<String> suggestions,
            List<AiReviewTrendVO> charts) {
        this(id, role, content, model, sources, createTime, dataSources, suggestions, charts, List.of());
    }

    /** Backwards-compatible 8-arg constructor for callers without inline chart payloads. */
    public AiMessageView(
            Long id,
            String role,
            String content,
            String model,
            JsonNode sources,
            LocalDateTime createTime,
            List<String> dataSources,
            List<String> suggestions) {
        this(id, role, content, model, sources, createTime, dataSources, suggestions, List.of(), List.of());
    }

    /** Backwards-compatible 6-arg constructor for callers predating V20261221 metadata columns. */
    public AiMessageView(
            Long id,
            String role,
            String content,
            String model,
            JsonNode sources,
            LocalDateTime createTime) {
        this(id, role, content, model, sources, createTime, List.of(), List.of(), List.of(), List.of());
    }
}

package com.jiakao.ydt.dto;

import com.jiakao.ydt.copilot.dto.AiActionCardVO;
import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.List;

@Data
public class AiChatResponse {
    public static final String CAPABILITY_RAG_UNAVAILABLE = "RAG_UNAVAILABLE";

    private String reply;
    private String model;
    private List<AiSource> sources;
    private String roleCode;
    private List<String> capabilities;
    private String turnId;
    private boolean retryable;
    private Long conversationId;
    private Long userMessageId;
    private Long assistantMessageId;
    private String conversationTitle;
    private List<String> dataSources = List.of();
    private List<String> suggestions = List.of();
    private List<AiReviewTrendVO> charts = List.of();
    private List<AiActionCardVO> actionCards = List.of();

    public AiChatResponse(String reply, String model) {
        this(reply, model, List.of());
    }

    public AiChatResponse(String reply, String model, List<AiSource> sources) {
        this(reply, model, sources, null, List.of());
    }

    public AiChatResponse(
            String reply,
            String model,
            List<AiSource> sources,
            String roleCode,
            List<String> capabilities) {
        this.reply = reply;
        this.model = model;
        this.sources = List.copyOf(sources == null ? List.of() : sources);
        this.roleCode = roleCode;
        this.capabilities = List.copyOf(capabilities == null ? List.of() : capabilities);
    }

    public void setDataSources(List<String> dataSources) {
        this.dataSources = List.copyOf(dataSources == null ? List.of() : dataSources);
    }

    public void setSuggestions(List<String> suggestions) {
        this.suggestions = List.copyOf(suggestions == null ? List.of() : suggestions);
    }

    public void setCharts(List<AiReviewTrendVO> charts) {
        this.charts = List.copyOf(charts == null ? List.of() : charts);
    }

    public void setActionCards(List<AiActionCardVO> actionCards) {
        this.actionCards = List.copyOf(actionCards == null ? List.of() : actionCards);
    }
}


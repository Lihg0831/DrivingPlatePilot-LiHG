package com.jiakao.ydt.dto;

import java.util.Objects;

public record AiChatStreamResult(AiChatResponse response, boolean complete) {

    public AiChatStreamResult {
        response = Objects.requireNonNull(response, "response");
    }
}

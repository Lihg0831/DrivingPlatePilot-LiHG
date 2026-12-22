package com.jiakao.ydt.dto;

import java.util.List;

/**
 * Cold-start or role-scoped suggested prompts for the homepage AI chat.
 */
public record AiSuggestionsResponse(String roleCode, List<String> suggestions) {

    public AiSuggestionsResponse {
        suggestions = List.copyOf(suggestions == null ? List.of() : suggestions);
    }
}

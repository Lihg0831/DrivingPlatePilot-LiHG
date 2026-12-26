package com.jiakao.ydt.chat.dto;

import java.util.List;

public record ChatSuggestionsVO(
        String perspective,
        String source,
        List<String> suggestions
) {
}

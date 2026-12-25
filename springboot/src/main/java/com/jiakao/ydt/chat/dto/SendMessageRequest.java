package com.jiakao.ydt.chat.dto;

import java.util.List;
import java.util.Map;

public record SendMessageRequest(
        String clientMsgId,
        String msgType,
        String content,
        Map<String, Object> payload,
        Long replyToMsgId,
        List<Long> mentionUserIds,
        Boolean mentionAll
) {
}

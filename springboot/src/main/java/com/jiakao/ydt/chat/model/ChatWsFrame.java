package com.jiakao.ydt.chat.model;

import java.util.UUID;

public record ChatWsFrame(
        String type,
        String reqId,
        Long convId,
        long ts,
        Object data
) {
    public static ChatWsFrame of(String type, Long convId, Object data) {
        return new ChatWsFrame(type, UUID.randomUUID().toString(), convId, System.currentTimeMillis(), data);
    }

    public static ChatWsFrame reply(String type, String reqId, Long convId, Object data) {
        return new ChatWsFrame(type, reqId, convId, System.currentTimeMillis(), data);
    }
}

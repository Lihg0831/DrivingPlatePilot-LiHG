package com.jiakao.ydt.chat.dto;

public record WsTicketVO(
        String ticket,
        int expiresInSec,
        String wsPath
) {
}

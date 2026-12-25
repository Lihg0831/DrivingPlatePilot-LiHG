package com.jiakao.ydt.chat.dto;

public record ReadReceiptVO(
        Long conversationId,
        Long lastReadMsgId,
        String readerIdentityKey
) {
}

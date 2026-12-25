package com.jiakao.ydt.chat.ws;

import com.jiakao.ydt.chat.model.ChatIdentity;

@FunctionalInterface
public interface ChatReadMarker {
    void markReadFromWs(ChatIdentity actor, Long convId, Long lastReadMsgId);
}

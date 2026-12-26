package com.jiakao.ydt.chat.service;

import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.model.ChatIdentity;

import java.util.Map;

public interface ChatBusinessCardBuilder {

    record BuiltCard(String payloadJson, String previewText) {}

    BuiltCard buildCard(ChatIdentity actor, BizChatConversation conv, String msgType, Map<String, Object> payloadParams);
}

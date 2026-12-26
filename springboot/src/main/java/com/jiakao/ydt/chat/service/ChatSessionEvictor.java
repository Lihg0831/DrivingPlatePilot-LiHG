package com.jiakao.ydt.chat.service;

@FunctionalInterface
public interface ChatSessionEvictor {
    void evictIdentity(String identityKey, String reason);
}

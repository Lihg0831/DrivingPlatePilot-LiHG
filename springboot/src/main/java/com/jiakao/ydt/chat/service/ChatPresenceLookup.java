package com.jiakao.ydt.chat.service;

@FunctionalInterface
public interface ChatPresenceLookup {
    boolean isOnline(String identityKey);
}

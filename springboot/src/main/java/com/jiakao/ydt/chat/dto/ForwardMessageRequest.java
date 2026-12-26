package com.jiakao.ydt.chat.dto;

import java.util.List;

public record ForwardMessageRequest(List<Long> targetConversationIds) {}

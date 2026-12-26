package com.jiakao.ydt.chat.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public record ChatMessageVO(
        Long id,
        Long conversationId,
        String clientMsgId,
        String senderIdentityType,
        Long senderUserId,
        Long senderGuestSessionId,
        String senderIdentityKey,
        String senderRole,
        String senderName,
        boolean mine,
        String msgType,
        String content,
        Map<String, Object> payload,
        Long replyToMsgId,
        Map<String, Object> replySnapshot,
        boolean replyRecalled,
        List<Long> mentionUserIds,
        boolean mentionAll,
        boolean pinnedEssence,
        Long pinnedEssenceBy,
        LocalDateTime pinnedEssenceAt,
        boolean recalled,
        LocalDateTime recalledAt,
        List<ReactionSummaryVO> reactions,
        int readCount,
        int totalReaders,
        LocalDateTime createTime
) {
}

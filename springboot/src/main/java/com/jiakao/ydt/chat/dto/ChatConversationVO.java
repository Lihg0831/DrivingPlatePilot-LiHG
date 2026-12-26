package com.jiakao.ydt.chat.dto;

import java.time.LocalDateTime;

public record ChatConversationVO(
        Long id,
        String convType,
        String status,
        String title,
        String peerRole,
        Long peerUserId,
        Long peerGuestSessionId,
        String peerIdentityKey,
        String peerAvatar,
        String schoolName,
        Long schoolId,
        Long coachId,
        boolean online,
        String memberRole,
        String membershipStatus,
        int memberCount,
        int unreadCount,
        int mentionUnreadCount,
        boolean pinned,
        boolean muted,
        String announcement,
        Long lastMsgId,
        String lastMsgPreview,
        LocalDateTime lastMsgTime,
        Long lastReadMsgId,
        Long peerLastReadMsgId
) {
}

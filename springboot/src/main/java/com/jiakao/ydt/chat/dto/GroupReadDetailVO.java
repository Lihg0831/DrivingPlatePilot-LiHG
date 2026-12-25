package com.jiakao.ydt.chat.dto;

import java.util.List;

public record GroupReadDetailVO(
        Long messageId,
        int readCount,
        int unreadCount,
        List<MemberBrief> readMembers,
        List<MemberBrief> unreadMembers
) {
    public record MemberBrief(Long userId, String displayName, String roleCode) {}
}

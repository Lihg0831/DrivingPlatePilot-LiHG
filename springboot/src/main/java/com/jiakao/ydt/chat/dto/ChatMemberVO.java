package com.jiakao.ydt.chat.dto;

public record ChatMemberVO(
        Long userId,
        String identityKey,
        String displayName,
        String avatar,
        String roleCode,
        String memberRole,
        String membershipStatus,
        boolean online
) {
}

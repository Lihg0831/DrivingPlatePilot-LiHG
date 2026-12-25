package com.jiakao.ydt.chat.dto;

public record ChatContactVO(
        Long userId,
        String displayName,
        String avatar,
        String roleCode,
        Long schoolId,
        String schoolName,
        String relationTag,
        boolean online
) {
}

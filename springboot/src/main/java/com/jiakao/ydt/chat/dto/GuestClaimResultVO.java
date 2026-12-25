package com.jiakao.ydt.chat.dto;

public record GuestClaimResultVO(
        int claimedCount,
        int activeUpgradedCount,
        int readOnlyArchivedCount
) {
}

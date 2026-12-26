package com.jiakao.ydt.chat.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Objects;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatIdentity(
        ParticipantType type,
        Long userId,
        Long guestSessionId,
        String roleCode,
        Long schoolId,
        String displayName
) {
    public static ChatIdentity user(Long userId, String roleCode, Long schoolId, String displayName) {
        Objects.requireNonNull(userId, "userId");
        return new ChatIdentity(ParticipantType.USER, userId, null, roleCode, schoolId,
                displayName == null || displayName.isBlank() ? "用户" + userId : displayName);
    }

    public static ChatIdentity guest(Long guestSessionId, String displayName) {
        Objects.requireNonNull(guestSessionId, "guestSessionId");
        return new ChatIdentity(ParticipantType.GUEST, null, guestSessionId, ChatConstants.ROLE_GUEST, null,
                displayName == null || displayName.isBlank() ? "访客" : displayName);
    }

    @JsonIgnore
    public boolean isUser() {
        return type == ParticipantType.USER;
    }

    @JsonIgnore
    public boolean isGuest() {
        return type == ParticipantType.GUEST;
    }

    @JsonIgnore
    public long participantUserId() {
        return isUser() && userId != null ? userId : 0L;
    }

    @JsonIgnore
    public long participantGuestSessionId() {
        return isGuest() && guestSessionId != null ? guestSessionId : 0L;
    }

    @JsonIgnore
    public String identityKey() {
        return isUser() ? "USER:" + userId : "GUEST:" + guestSessionId;
    }
}

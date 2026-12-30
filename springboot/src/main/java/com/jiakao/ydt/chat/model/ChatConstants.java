package com.jiakao.ydt.chat.model;

import java.util.Set;

public final class ChatConstants {

    private ChatConstants() {}

    public static final String ROLE_GUEST = "GUEST";

    public static final String CONV_DIRECT = "DIRECT";
    public static final String CONV_GUEST_INQUIRY = "GUEST_INQUIRY";
    public static final String CONV_SCHOOL_COACH_GROUP = "SCHOOL_COACH_GROUP";
    public static final String CONV_COACH_STUDENT_GROUP = "COACH_STUDENT_GROUP";

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_READ_ONLY = "READ_ONLY";
    public static final String STATUS_CLOSED = "CLOSED";

    public static final String MEMBER_ROLE_OWNER = "OWNER";
    public static final String MEMBER_ROLE_MEMBER = "MEMBER";

    public static final String MEMBERSHIP_ACTIVE = "ACTIVE";
    public static final String MEMBERSHIP_READ_ONLY_LEFT = "READ_ONLY_LEFT";

    public static final String SENDER_SYSTEM = "SYSTEM";

    public static final String MSG_TEXT = "TEXT";
    public static final String MSG_STICKER = "STICKER";
    public static final String MSG_IMAGE = "IMAGE";
    public static final String MSG_AUDIO = "AUDIO";
    public static final String MSG_CARD_SCHOOL_INQUIRY = "CARD_SCHOOL_INQUIRY";
    public static final String MSG_CARD_WRONG_QUESTION = "CARD_WRONG_QUESTION";
    public static final String MSG_CARD_APPOINTMENT = "CARD_APPOINTMENT";
    public static final String MSG_CARD_ENROLL_INVITE = "CARD_ENROLL_INVITE";
    public static final String MSG_SYSTEM_TIP = "SYSTEM_TIP";

    public static final Set<String> GROUP_CONV_TYPES = Set.of(
            CONV_SCHOOL_COACH_GROUP,
            CONV_COACH_STUDENT_GROUP
    );

    public static final Set<String> CARD_MSG_TYPES = Set.of(
            MSG_CARD_SCHOOL_INQUIRY,
            MSG_CARD_WRONG_QUESTION,
            MSG_CARD_APPOINTMENT,
            MSG_CARD_ENROLL_INVITE
    );

    public static final String GUEST_TOKEN_HEADER = "X-Guest-Token";

    public static boolean isGroupType(String convType) {
        return convType != null && GROUP_CONV_TYPES.contains(convType);
    }

    public static String directRelationKey(Long userA, Long userB) {
        long min = Math.min(userA, userB);
        long max = Math.max(userA, userB);
        return "DIRECT:U" + min + ":U" + max;
    }

    public static String guestInquiryRelationKey(Long guestSessionId, Long schoolId) {
        return "GUEST_INQ:G" + guestSessionId + ":S" + schoolId;
    }

    public static String schoolCoachGroupRelationKey(Long schoolId) {
        return "GROUP_SC:S" + schoolId;
    }

    public static String coachStudentGroupRelationKey(Long coachId) {
        return "GROUP_CS:C" + coachId;
    }
}

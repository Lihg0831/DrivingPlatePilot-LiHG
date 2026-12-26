package com.jiakao.ydt.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_chat_participant")
public class BizChatParticipant {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long conversationId;
    private String identityType;
    private Long userId;
    private Long guestSessionId;
    private String roleCode;
    private String memberRole;
    private String membershipStatus;
    private Long joinedAtMsgId;
    private Long leftAtMsgId;
    private Integer unreadCount;
    private Integer mentionUnreadCount;
    private Long lastReadMsgId;
    private Integer pinned;
    private Integer muted;
    private LocalDateTime joinedAt;
    private LocalDateTime updateTime;
}

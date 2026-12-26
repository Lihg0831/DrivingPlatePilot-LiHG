package com.jiakao.ydt.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_chat_message")
public class BizChatMessage {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long conversationId;
    private String clientMsgId;
    private String senderIdentityType;
    private Long senderUserId;
    private Long senderGuestSessionId;
    private String senderRole;
    private String senderNameSnapshot;
    private String msgType;
    private String content;
    private String payloadJson;
    private Long replyToMsgId;
    private String replySnapshotJson;
    private String mentionUserIdsJson;
    private Integer mentionAll;
    private Integer isPinnedEssence;
    private Long pinnedEssenceBy;
    private LocalDateTime pinnedEssenceAt;
    private Integer recalled;
    private LocalDateTime recalledAt;
    private LocalDateTime createTime;
}

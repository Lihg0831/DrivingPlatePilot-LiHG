package com.jiakao.ydt.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_chat_message_reaction")
public class BizChatMessageReaction {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long conversationId;
    private Long messageId;
    private String identityType;
    private Long userId;
    private Long guestSessionId;
    private String emojiCode;
    private LocalDateTime createTime;
}

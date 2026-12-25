package com.jiakao.ydt.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_chat_conversation")
public class BizChatConversation {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String convType;
    private String relationKey;
    private String title;
    private Long schoolId;
    private Long coachId;
    private String status;
    private String announcement;
    private Long announcementUpdatedBy;
    private LocalDateTime announcementUpdatedAt;
    private Long lastMsgId;
    private String lastMsgPreview;
    private LocalDateTime lastMsgTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

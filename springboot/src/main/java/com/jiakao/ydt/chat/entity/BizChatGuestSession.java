package com.jiakao.ydt.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_chat_guest_session")
public class BizChatGuestSession {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String tokenHash;
    private String displayName;
    private String clientIpHash;
    private Long claimedUserId;
    private LocalDateTime claimedAt;
    private LocalDateTime lastActiveTime;
    private LocalDateTime expireTime;
    private LocalDateTime createTime;
}

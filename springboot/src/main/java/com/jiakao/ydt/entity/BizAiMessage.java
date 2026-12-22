package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_ai_message")
public class BizAiMessage {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long conversationId;
    private Long userId;
    private String roleCode;
    private String messageRole;
    private String content;
    private String model;
    private String sourcesJson;
    private String dataSourcesJson;
    private String suggestionsJson;
    private String requestId;
    private String status;
    private LocalDateTime createTime;
}

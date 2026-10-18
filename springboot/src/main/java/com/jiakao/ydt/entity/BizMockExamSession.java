package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Server-owned mock exam snapshot. The client only receives the opaque token.
 */
@Data
@TableName("biz_mock_exam_session")
public class BizMockExamSession {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** SHA-256 of the opaque session token returned to the client. */
    @TableField("session_token")
    private String sessionToken;

    /** Null means the session belongs to a visitor and must never be persisted as a record. */
    @TableField("user_id")
    private Long userId;

    private Integer subject;
    private String mode;

    @TableField("question_ids_json")
    private String questionIdsJson;

    @TableField("started_at")
    private LocalDateTime startedAt;

    @TableField("expires_at")
    private LocalDateTime expiresAt;

    private String status;

    @TableField("submitted_at")
    private LocalDateTime submittedAt;

    private LocalDateTime createTime;
}

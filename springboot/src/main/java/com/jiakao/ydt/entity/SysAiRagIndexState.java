package com.jiakao.ydt.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.Instant;

@Data
@TableName("sys_ai_rag_index_state")
public class SysAiRagIndexState {

    @TableId(type = IdType.INPUT)
    private Long id;
    private String collectionName;
    private String status;
    private Boolean running;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer lastSubject;
    private Boolean lastRebuild;
    private Integer sourceCount;
    private Integer processedCount;
    private Integer indexedCount;
    private Integer skippedCount;
    private Integer deletedCount;
    private Integer pendingSyncCount;
    private Integer failedCount;
    private Long durationMs;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String firstFailure;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Instant lastStartedAt;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Instant lastCompletedAt;
    private Instant updateTime;
}

package com.jiakao.ydt.compliance.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("biz_data_export_task")
public class BizDataExportTask {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    /** PENDING / READY / FAILED / EXPIRED */
    private String status;
    private Long mediaFileId;
    private LocalDateTime expiresAt;
    private String errorMessage;
    private LocalDateTime createdAt;
    private LocalDateTime completedAt;
}
